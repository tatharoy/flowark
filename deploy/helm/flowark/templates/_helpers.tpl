{{/* Chart name. */}}
{{- define "flowark.name" -}}
{{- default .Chart.Name .Values.nameOverride | trunc 63 | trimSuffix "-" -}}
{{- end -}}

{{/* Full name prefix of every resource (truncated so that "-agent" and the like still fit 63 characters). */}}
{{- define "flowark.fullname" -}}
{{- if .Values.fullnameOverride -}}
{{- .Values.fullnameOverride | trunc 50 | trimSuffix "-" -}}
{{- else -}}
{{- $name := default .Chart.Name .Values.nameOverride -}}
{{- if contains $name .Release.Name -}}
{{- .Release.Name | trunc 50 | trimSuffix "-" -}}
{{- else -}}
{{- printf "%s-%s" .Release.Name $name | trunc 50 | trimSuffix "-" -}}
{{- end -}}
{{- end -}}
{{- end -}}

{{- define "flowark.api.fullname" -}}{{ include "flowark.fullname" . }}-api{{- end -}}
{{- define "flowark.web.fullname" -}}{{ include "flowark.fullname" . }}-web{{- end -}}
{{- define "flowark.agent.fullname" -}}{{ include "flowark.fullname" . }}-agent{{- end -}}

{{- define "flowark.chart" -}}
{{- printf "%s-%s" .Chart.Name .Chart.Version | replace "+" "_" | trunc 63 | trimSuffix "-" -}}
{{- end -}}

{{/* Labels common to every resource. */}}
{{- define "flowark.labels" -}}
helm.sh/chart: {{ include "flowark.chart" . }}
app.kubernetes.io/name: {{ include "flowark.name" . }}
app.kubernetes.io/instance: {{ .Release.Name }}
app.kubernetes.io/version: {{ .Chart.AppVersion | quote }}
app.kubernetes.io/managed-by: {{ .Release.Service }}
app.kubernetes.io/part-of: flowark
{{- end -}}

{{/* Selector labels of one component. Call with (dict "ctx" $ "component" "api"). */}}
{{- define "flowark.selectorLabels" -}}
app.kubernetes.io/name: {{ include "flowark.name" .ctx }}
app.kubernetes.io/instance: {{ .ctx.Release.Name }}
app.kubernetes.io/component: {{ .component }}
{{- end -}}

{{/* Full labels of one component. Call with (dict "ctx" $ "component" "api"). */}}
{{- define "flowark.componentLabels" -}}
{{ include "flowark.labels" .ctx }}
app.kubernetes.io/component: {{ .component }}
{{- end -}}

{{/* Image reference. Call with (dict "ctx" $ "image" .Values.api.image). */}}
{{- define "flowark.image" -}}
{{- $registry := .ctx.Values.image.registry -}}
{{- $tag := .image.tag | default .ctx.Values.image.tag | default .ctx.Chart.AppVersion -}}
{{- if $registry -}}
{{- printf "%s/%s:%s" (trimSuffix "/" $registry) .image.repository (toString $tag) -}}
{{- else -}}
{{- printf "%s:%s" .image.repository (toString $tag) -}}
{{- end -}}
{{- end -}}

{{/* Service account of api and web. */}}
{{- define "flowark.serviceAccountName" -}}
{{- if .Values.serviceAccount.create -}}
{{- default (include "flowark.fullname" .) .Values.serviceAccount.name -}}
{{- else -}}
{{- default "default" .Values.serviceAccount.name -}}
{{- end -}}
{{- end -}}

{{/* Service account of the agent. */}}
{{- define "flowark.agent.serviceAccountName" -}}
{{- if .Values.agent.serviceAccount.create -}}
{{- default (include "flowark.agent.fullname" .) .Values.agent.serviceAccount.name -}}
{{- else -}}
{{- default "default" .Values.agent.serviceAccount.name -}}
{{- end -}}
{{- end -}}

{{/* Secret and key holding FLOWARK_SECURITY_SECRET. */}}
{{- define "flowark.securitySecretName" -}}
{{- default (printf "%s-security" (include "flowark.fullname" .)) .Values.api.securitySecret.existingSecret -}}
{{- end -}}

{{/* Database port, defaulted per type. */}}
{{- define "flowark.databasePort" -}}
{{- $type := .Values.database.type -}}
{{- if .Values.database.port -}}
{{- .Values.database.port | toString -}}
{{- else if eq $type "postgres" -}}5432
{{- else if eq $type "mysql" -}}3306
{{- else if eq $type "oracle" -}}1521
{{- end -}}
{{- end -}}

{{/* Comma-separated CORS origins: api.corsAllowedOrigins, else the ingress hosts, else http://localhost:5173. */}}
{{- define "flowark.corsOrigins" -}}
{{- if .Values.api.corsAllowedOrigins -}}
{{- join "," .Values.api.corsAllowedOrigins -}}
{{- else if and .Values.ingress.enabled .Values.ingress.hosts -}}
{{- $tlsHosts := list -}}
{{- range .Values.ingress.tls -}}
{{- $tlsHosts = concat $tlsHosts (default (list) .hosts) -}}
{{- end -}}
{{- $origins := list -}}
{{- range .Values.ingress.hosts -}}
{{- if .host -}}
{{- $scheme := ternary "https" "http" (has .host $tlsHosts) -}}
{{- $origins = append $origins (printf "%s://%s" $scheme .host) -}}
{{- end -}}
{{- end -}}
{{- if $origins -}}
{{- join "," $origins -}}
{{- else -}}
http://localhost:5173
{{- end -}}
{{- else -}}
http://localhost:5173
{{- end -}}
{{- end -}}

{{/* Secret reference the agent resolves for one credential. Call with (dict "ctx" $ "key" "dynatraceToken"). */}}
{{- define "flowark.agent.secretRef" -}}
{{- $keys := .ctx.Values.agent.secrets.keys -}}
{{- if not (hasKey $keys .key) -}}
{{- fail (printf "agent credential %q is not a key of agent.secrets.keys" .key) -}}
{{- end -}}
{{- $name := get $keys .key -}}
{{- if eq .ctx.Values.agent.secrets.mode "file" -}}
{{- printf "file:%s/%s" (trimSuffix "/" .ctx.Values.agent.secrets.mountPath) $name -}}
{{- else -}}
{{- printf "env:%s" $name -}}
{{- end -}}
{{- end -}}

{{/* Whether a Secret volume or CSI volume holds the agent's credential files. */}}
{{- define "flowark.agent.fileVolume" -}}
{{- if eq .Values.agent.secrets.mode "file" -}}
{{- if .Values.secretsStore.agent.enabled -}}csi{{- else if .Values.agent.secrets.existingSecret -}}secret{{- end -}}
{{- end -}}
{{- end -}}

{{/* NetworkPolicy egress rule for DNS (any resolver, UDP and TCP 53). */}}
{{- define "flowark.networkPolicy.dns" -}}
- ports:
    - port: 53
      protocol: UDP
    - port: 53
      protocol: TCP
{{- end -}}

{{/* Fails early on settings that cannot work. */}}
{{- define "flowark.validate" -}}
{{- $type := .Values.database.type -}}
{{- if not (has $type (list "sqlite" "postgres" "mysql" "oracle")) -}}
{{- fail (printf "database.type must be sqlite, postgres, mysql or oracle (got %q)" $type) -}}
{{- end -}}
{{- if ne $type "sqlite" -}}
{{- if and (not .Values.database.host) (not .Values.database.jdbcUrl) -}}
{{- fail (printf "database.host (or database.jdbcUrl) is required when database.type is %s" $type) -}}
{{- end -}}
{{- if not .Values.database.existingSecret -}}
{{- fail (printf "database.existingSecret (a Secret with the password under database.passwordKey) is required when database.type is %s" $type) -}}
{{- end -}}
{{- end -}}
{{- if .Values.agent.enabled -}}
{{- if not (has .Values.agent.secrets.mode (list "env" "file")) -}}
{{- fail "agent.secrets.mode must be env or file" -}}
{{- end -}}
{{- if and (eq .Values.agent.secrets.mode "env") .Values.secretsStore.agent.enabled -}}
{{- fail "secretsStore.agent.enabled mounts credentials as files: set agent.secrets.mode to file" -}}
{{- end -}}
{{- end -}}
{{- end -}}
