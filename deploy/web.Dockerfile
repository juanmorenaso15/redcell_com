# Compila el frontend y lo sirve con Caddy (contexto: la raíz del repositorio).
FROM node:22-alpine AS build
WORKDIR /app
COPY redcell-soat-web/package.json redcell-soat-web/package-lock.json ./
RUN npm ci
COPY redcell-soat-web/ ./
ARG VITE_API_URL=""
ENV VITE_API_URL=$VITE_API_URL
RUN npm run build

FROM caddy:2-alpine
COPY --from=build /app/dist /srv
COPY deploy/Caddyfile /etc/caddy/Caddyfile
