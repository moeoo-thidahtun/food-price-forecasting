# Build the React application using the existing dependency lockfile.
FROM node:24-bookworm-slim AS build

WORKDIR /app

COPY package.json package-lock.json ./

# Install build dependencies as well as runtime dependencies.
RUN npm ci

COPY index.html vite.config.js ./
COPY src/ ./src/
COPY public/ ./public/

# Vite embeds this public API path into the production JavaScript.
ENV VITE_API_BASE_URL=/api

RUN npm run build


# Serve the production build and proxy API requests.
FROM nginx:stable-alpine AS runtime

COPY nginx.conf /etc/nginx/conf.d/default.conf

COPY --from=build /app/dist/ /usr/share/nginx/html/

EXPOSE 80

CMD ["nginx", "-g", "daemon off;"]
