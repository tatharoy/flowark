// Package kube runs Flowark in a local Kubernetes cluster (minikube) with the Helm chart: it turns the answers of setup into the chart's
// values and the Secrets, builds or pulls the images, installs the release and keeps a port-forward open so the browser can reach it.
package kube

import (
	"fmt"
	"sort"
	"strings"

	"github.com/tatharoy/flowark/apps/flowcli/internal/catalog"
	"github.com/tatharoy/flowark/apps/flowcli/internal/state"
	"github.com/tatharoy/flowark/apps/flowcli/internal/targets/docker"
	"gopkg.in/yaml.v3"
)

// The names flowcli uses in the cluster.
const (
	Release          = "flowark"
	Namespace        = "flowark"
	Context          = "minikube"
	SecurityName     = "flowark-security"      // the Secret holding FLOWARK_SECURITY_SECRET
	AgentSecretsName = "flowark-agent-secrets" // the Secret holding the agent's keys
	DataClaim        = "flowark-api-data"      // the volume claim of the SQLite database
	SecurityKey      = "FLOWARK_SECURITY_SECRET"
)

// Inputs is what the values are built from.
type Inputs struct {
	State   *state.State
	Catalog *catalog.Catalog
	// Resolve reads a secret from its reference (the keychain, a private .env, Vault).
	Resolve func(ref string) (string, error)
}

// Spec is everything an installation needs, built from the answers.
type Spec struct {
	Values  string     // the chart values flowcli sets (on top of the chart's values-minikube.yaml)
	Secrets string     // the two Secrets as one YAML file
	Build   docker.Env // the .env of a build from source (the company's sites, so the images build behind a firewall)
	Missing []string   // secrets that are listed in the setup but not stored yet
	WebPort int        // the local port of the port-forward
}

// BuildSpec turns the answers of setup into the chart values and the Secrets.
func BuildSpec(in Inputs) (Spec, error) {
	s := in.State
	spec := Spec{WebPort: 5173}
	fromSource := s.Str("version.source") == "source"

	// the images: built locally and loaded into minikube, or pulled from the registry
	image := map[string]any{}
	if fromSource {
		image["tag"], image["pullPolicy"] = "local", "Never"
	} else {
		registry := in.Catalog.Release.ImagesRegistry
		if m := strings.TrimRight(s.Str("mirrors.registry"), "/"); m != "" {
			registry = m
		}
		image["registry"], image["tag"], image["pullPolicy"] = registry, docker.ImageTag, "Always"
	}

	public := s.Str("security.cors")
	if public == "" {
		public = "http://localhost:5173"
	}
	if port := docker.LocalPort(public); port != "" {
		fmt.Sscanf(port, "%d", &spec.WebPort)
	}

	values := map[string]any{
		"image": image,
		"api": map[string]any{
			"seed":               s.Bool("security.seed"),
			"corsAllowedOrigins": []string{public},
			"securitySecret":     map[string]any{"existingSecret": SecurityName, "key": SecurityKey},
		},
		// reached through a port-forward: nothing to install in the cluster for an ingress
		"ingress": map[string]any{"enabled": false},
	}

	agent := map[string]any{"enabled": s.Bool("ai.enabled")}
	if s.Bool("ai.enabled") {
		if v := s.Str("ai.FLOWARK_DT_URL"); v != "" {
			agent["dynatrace"] = map[string]any{"environmentUrl": v}
		}
		if v := s.Str("ai.FLOWARK_DD_SITE"); v != "" {
			agent["datadog"] = map[string]any{"site": v}
		}
		if v := s.Str("ai.FLOWARK_SPLUNK_URL"); v != "" {
			agent["splunk"] = map[string]any{"url": v}
		}
		if v := s.Str("ai.loglevel"); v != "" {
			agent["logLevel"] = v
		}
		if s.Str("ai.llm") == "gateway" {
			// the chart reads the model key from the name given as anthropicApiKey, so the gateway's key goes there
			agent["llm"] = map[string]any{"route": "gateway", "gateway": map[string]any{"url": s.Str("llm.FLOWARK_AGENT__LLM__GATEWAY__URL")}}
			agent["secrets"] = map[string]any{"keys": map[string]any{"anthropicApiKey": "FLOWARK_AGENT_GATEWAY_KEY"}}
		}
	}
	values["agent"] = agent

	out, err := yaml.Marshal(values)
	if err != nil {
		return spec, err
	}
	spec.Values = "# Written by flowcli from your setup, on top of values-minikube.yaml. Do not put secrets here.\n" + string(out)

	// the Secrets: the security key (required) and the agent's keys that are stored (the rest are reported as missing)
	security, err := in.Resolve(s.Secrets[SecurityKey])
	if err != nil || security == "" {
		return spec, fmt.Errorf("the security key is not stored: run flowcli setup --restart to create it again")
	}
	agentKeys := map[string]any{}
	names := make([]string, 0, len(s.Secrets))
	for n := range s.Secrets {
		if n != SecurityKey && n != "FLOWARK_PG_PASSWORD" {
			names = append(names, n)
		}
	}
	sort.Strings(names)
	for _, n := range names {
		v, err := in.Resolve(s.Secrets[n])
		if err != nil || v == "" {
			spec.Missing = append(spec.Missing, n)
			continue
		}
		agentKeys[n] = v
	}
	docs := []map[string]any{secret(SecurityName, map[string]any{SecurityKey: security})}
	if len(agentKeys) > 0 {
		docs = append(docs, secret(AgentSecretsName, agentKeys))
	}
	var b strings.Builder
	for i, d := range docs {
		raw, err := yaml.Marshal(d)
		if err != nil {
			return spec, err
		}
		if i > 0 {
			b.WriteString("---\n")
		}
		b.Write(raw)
	}
	spec.Secrets = b.String()

	build, err := docker.BuildEnv(docker.Inputs{State: s, Catalog: in.Catalog, Resolve: in.Resolve})
	if err != nil {
		return spec, err
	}
	spec.Build = docker.Env{Values: map[string]string{}}
	for k, v := range build.Values { // only what a build reads: the company's sites
		if isBuildSetting(k) {
			spec.Build.Values[k] = v
		}
	}
	return spec, nil
}

func secret(name string, data map[string]any) map[string]any {
	return map[string]any{
		"apiVersion": "v1", "kind": "Secret", "type": "Opaque",
		"metadata":   map[string]any{"name": name, "namespace": Namespace},
		"stringData": data,
	}
}

// isBuildSetting reports whether a variable of the .env is read by a build from source (the images and download sites).
func isBuildSetting(name string) bool {
	for _, prefix := range []string{"FLOWARK_MAVEN_", "FLOWARK_GRADLE_", "FLOWARK_NPM_", "FLOWARK_PYPI_", "FLOWARK_DTCTL_", "FLOWARK_PUP_", "FLOWARK_SPLUNKCTL_",
		"FLOWARK_JAVA_", "FLOWARK_NODE_", "FLOWARK_NGINX_", "FLOWARK_PYTHON_", "FLOWARK_UV_"} {
		if strings.HasPrefix(name, prefix) {
			return true
		}
	}
	return false
}
