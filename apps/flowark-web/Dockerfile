# Flowark web image: the production build of the React app, served by nginx, which also proxies /api (and Swagger)
# to the API so the browser talks to one origin. Build from this folder:
#   docker build -t flowark-web apps/flowark-web
#
# FLOWARK_API_URL is where nginx finds the API (default http://api:8080, the compose service name).
#
# NODE_BUILD_IMAGE / NGINX_RUNTIME_IMAGE: override with --build-arg (docker-compose.yml's build.args does this from
# FLOWARK_NODE_BUILD_IMAGE / FLOWARK_NGINX_RUNTIME_IMAGE) to build from your organization's own vulnerability-patched
# Node and nginx images instead of the public ones.
#
# NPM_REGISTRY: your company's npm registry (an Artifactory or Nexus npm repository) instead of registry.npmjs.org. The packages' integrity
# hashes in package-lock.json are still checked. Empty keeps the public registry.
ARG NODE_BUILD_IMAGE=node:24-alpine
ARG NGINX_RUNTIME_IMAGE=nginxinc/nginx-unprivileged:1.27-alpine

FROM ${NODE_BUILD_IMAGE} AS build
ARG NPM_REGISTRY=""
WORKDIR /app
COPY package.json package-lock.json ./
RUN if [ -n "$NPM_REGISTRY" ]; then npm config set registry "$NPM_REGISTRY"; fi \
    && npm ci --no-audit --no-fund
COPY . .
RUN npm run build

FROM ${NGINX_RUNTIME_IMAGE}
ENV FLOWARK_API_URL=http://api:8080
COPY nginx.conf.template /etc/nginx/templates/default.conf.template
COPY --from=build /app/dist /usr/share/nginx/html
EXPOSE 8080
