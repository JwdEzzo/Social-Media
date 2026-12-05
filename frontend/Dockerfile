# ---- build stage: Node builds dist/ ----
FROM node:24-alpine AS build
WORKDIR /app

# Lockfile first: npm ci reruns only when dependencies change
COPY package.json package-lock.json ./
RUN npm ci

COPY . .
# Vite inlines VITE_* into the bundle, so the backend address is fixed per image.
# Left unset, src/api/config.ts falls back to http://localhost:8080/api/instagram.
ARG VITE_API_URL
ENV VITE_API_URL=$VITE_API_URL
RUN npm run build

# ---- run stage: nginx serves the static files ----
FROM nginx:alpine
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /app/dist /usr/share/nginx/html
EXPOSE 80
