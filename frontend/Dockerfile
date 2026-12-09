FROM node:24-alpine AS build
WORKDIR /app
COPY package*.json ./
RUN npm ci --no-fund
COPY . .
ARG REACT_APP_API_URL=/
ENV REACT_APP_API_URL=${REACT_APP_API_URL}
RUN npm run build

FROM nginx/nginx-unprivileged:1.31.10-alpine3.24
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /app/build /usr/share/nginx/html
USER 101:101
EXPOSE 8080
HEALTHCHECK --interval=15s --timeout=5s --start-period=10s --retries=5 CMD wget -q -O /dev/null http://localhost:8080/ || exit 1
