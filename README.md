<div align="center">

# 🤖 Recommendation Service

**Персональная лента, социальный граф и семантический поиск FitFlow.**

[FitFlow overview](https://github.com/Maru3022/project-hub) · [GitHub Actions](https://github.com/Maru3022/Recommendation-Service/actions)

![Java 21](https://img.shields.io/badge/Java-21-orange?logo=openjdk)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.4.2-6DB33F?logo=springboot)
![Spring AI](https://img.shields.io/badge/Spring%20AI-OpenAI-412991?logo=openai)
![Elasticsearch](https://img.shields.io/badge/Elasticsearch-kNN-005571?logo=elasticsearch)
![PostgreSQL](https://img.shields.io/badge/PostgreSQL-data-4169E1?logo=postgresql)
![Redis](https://img.shields.io/badge/Redis-cache-DC382D?logo=redis)

</div>

---

## 🧠 Что делает сервис

Recommendation Service формирует персональную ленту FitFlow, учитывая интересы пользователя, социальные связи, похожих пользователей, популярность и свежесть публикаций. Дополнительно сервис предоставляет API постов, социального графа и семантического поиска.

## 🧭 Навигация

- [Возможности](#-возможности)
- [Как строится лента](#-как-строится-лента)
- [AI и семантический поиск](#-ai-и-семантический-поиск)
- [API](#-api)
- [Архитектура](#-архитектура-и-данные)
- [Запуск](#-локальный-запуск)
- [Экосистема](#-экосистема-fitflow)

## 🚀 Возможности

| Возможность | Что даёт |
|---|---|
| Персональная лента | Сочетает несколько сигналов ранжирования |
| Following feed | Показывает публикации авторов, на которых подписан пользователь |
| Trending | Выделяет популярные публикации за скользящее временное окно |
| Social graph | Подписки, подписчики и действия пользователя |
| Semantic search | Векторный поиск по содержимому публикаций |
| AI explanation | Формирует объяснение релевантности результатов поиска |
| Interest profile | Обновляет вектор интересов на основе пользовательских действий |

## 🎯 Как строится лента

Текущая базовая формула ранжирования:

```text
score = 0.35 × social
      + 0.25 × collaborative
      + 0.20 × content
      + 0.15 × trending
      + 0.05 × freshness
```

| Сигнал | Смысл |
|---|---|
| Social | Публикации авторов, на которых подписан пользователь |
| Collaborative | Публикации от пользователей с похожими интересами |
| Content-based | Семантическая близость контента интересам пользователя |
| Trending | Engagement за скользящее окно 72 часа |
| Freshness | Уменьшение веса старых публикаций |

После сбора кандидаты дедуплицируются. Diversity guard ограничивает количество публикаций одного автора, а negative signals позволяют исключать скрытых пользователей.

<details>
<summary><strong>Факторы ранжирования подробнее</strong></summary>

- Для collaborative signal используется поиск похожих пользователей; результат кэшируется в Redis.
- Content-based signal сравнивает embedding публикации с embedding интересов пользователя.
- Trending учитывает действия аудитории за окно времени.
- Freshness использует экспоненциальное затухание по возрасту публикации.
- Веса и часть параметров вынесены в конфигурацию приложения.

</details>

## 🔎 AI и семантический поиск

```mermaid
flowchart TD
    Query[Текстовый запрос] --> Embed[Embedding Service]
    Embed --> Vector[Embedding vector]
    Vector --> KNN[Elasticsearch kNN]
    KNN -->|нет подходящих результатов| Fallback[Full-text fallback]
    KNN --> Results[Результаты поиска]
    Fallback --> Results
    Results --> Explain[AI explanation]
    Explain --> Response[API response]
```

Сервис использует embeddings для семантического поиска и формирования профиля интересов. Elasticsearch выполняет kNN-поиск, а при необходимости применяется текстовый fallback. AI-пояснение помогает объяснить, почему найденный материал может быть релевантен запросу.

> Для вызовов внешнего AI-провайдера требуется соответствующая конфигурация и API key. Не добавляйте ключи в Git.

## 🔌 API

Все пользовательские методы получают пользователя через заголовок `X-User-Id`; отдельный `userId` в query/path для этих операций не передаётся. В интеграционном сценарии заголовок устанавливает API Gateway после проверки JWT.

### Feed

| Метод | Endpoint | Назначение |
|---|---|---|
| GET | `/api/v1/feed/personalized?page=0&size=20` | Персональная лента; `X-User-Id` |
| GET | `/api/v1/feed/following?page=0&size=20` | Лента подписок; `X-User-Id` |
| GET | `/api/v1/feed/trending?page=0&size=20` | Популярные публикации; `X-User-Id` |
| GET | `/api/v1/feed/collaborative?limit=20` | Collaborative candidates; `X-User-Id` |
| GET | `/api/v1/feed/content-based?limit=20` | Content-based candidates; `X-User-Id` |
| GET | `/api/v1/feed/social?limit=20` | Social candidates; `X-User-Id` |
| POST | `/api/v1/feed/action` | Зафиксировать действие пользователя; `X-User-Id` |
| POST | `/api/v1/feed/invalidate` | Сбросить кэш ленты текущего пользователя; `X-User-Id` |

### Posts и social graph

| Метод | Endpoint | Назначение |
|---|---|---|
| POST | `/api/v1/posts` | Создать публикацию; `X-User-Id` |
| GET | `/api/v1/posts/{postId}` | Получить публикацию; `X-User-Id` |
| DELETE | `/api/v1/posts/{postId}` | Удалить свою публикацию; `X-User-Id` |
| POST | `/api/v1/posts/{postId}/actions` | Зафиксировать действие над публикацией; `X-User-Id` |
| GET | `/api/v1/posts/history` | История действий текущего пользователя; `X-User-Id` |
| POST | `/api/v1/social/follow/{targetId}` | Подписаться на пользователя; `X-User-Id` |
| DELETE | `/api/v1/social/follow/{targetId}` | Отписаться; `X-User-Id` |
| GET | `/api/v1/social/following` | Список подписок текущего пользователя; `X-User-Id` |
| GET | `/api/v1/social/followers` | Список подписчиков текущего пользователя; `X-User-Id` |

### Media

| Метод | Endpoint | Назначение |
|---|---|---|
| POST | `/api/v1/media` | Загрузить файл в multipart-поле `file` (до 25 MB) |
| GET | `/api/v1/media/{name}` | Скачать файл |

Контроллер проверяет тип содержимого и сигнатуру загружаемого файла; поддерживаются изображения, видео, PDF и текстовые/офисные форматы из реализации.

### Semantic search и диагностика

| Метод | Endpoint | Назначение |
|---|---|---|
| POST | `/api/v1/search/search` | Семантический поиск; `X-User-Id` |
| GET | `/swagger-ui.html` | Swagger UI |
| GET | `/actuator/health` | Health check |
| GET | `/actuator/prometheus` | Метрики |

## 🗺 Архитектура и данные

```mermaid
flowchart LR
    Gateway[API Gateway] --> Service[Recommendation Service]
    Service <--> Eureka[(Eureka)]
    Service --> PostgreSQL[(PostgreSQL)]
    Service --> Redis[(Redis)]
    Service --> Elastic[(Elasticsearch)]
    Kafka{{Kafka}} --> Service
    Service --> AI[External AI provider]
    Service --> Observability[Metrics / logs]
```

| Компонент | Роль |
|---|---|
| PostgreSQL | Публикации, действия и социальные связи |
| Redis | Кэш ленты, trending и похожих пользователей |
| Elasticsearch | Полнотекстовый и kNN-поиск |
| Kafka | Получение доменных событий платформы |
| Eureka | Service discovery |
| Prometheus / Grafana / Loki | Метрики и логирование |

## 🧰 Технологический стек

Java 21 · Spring Boot 4.1.4 · Spring AI · Spring Data JPA · PostgreSQL · Redis · Elasticsearch · Spring Kafka · Netflix Eureka Client · Resilience4j · Prometheus · Grafana · Loki · Docker · Kubernetes · Kustomize.

## Observability

Локальная конфигурация Prometheus, Grafana и Loki/Promtail описана в
[`docs/observability.md`](docs/observability.md). Для интеграции с FitFlow
стек присоединяется к существующей сети `fitflow-local_default`; Jaeger и OTel
Collector уже определены в Compose репозитории FitFlow.

```bash
docker compose -f docker-compose.observability.yml --env-file .env up -d loki prometheus promtail grafana
```

До запуска скопируйте `.env.example` в `.env` и задайте уникальные значения
`RECOMMENDATION_POSTGRES_PASSWORD` и `GRAFANA_ADMIN_PASSWORD`. Не коммитьте
`.env`; Grafana не разрешает анонимный доступ и не принимает пароль по умолчанию.

## ⚡ Локальный запуск

### Docker Compose — рекомендуемый вариант

```bash
git clone https://github.com/Maru3022/Recommendation-Service.git
cd Recommendation-Service
cp .env.example .env
docker compose up -d
```

Для AI-функций настройте OPENAI_API_KEY в локальном .env. Не публикуйте этот файл и не передавайте ключ в Git.

Проверить состояние:

```bash
docker compose ps
curl http://localhost:8026/actuator/health
```

### С observability stack

Вариант ниже подключает компоненты мониторинга к общей локальной сети FitFlow `fitflow-local_default`. Сначала запустите основной стек из репозитория [fitflow-local](https://github.com/Maru3022/fitflow-local), чтобы Docker создал эту внешнюю сеть. Без неё Compose-overlay завершится ошибкой.

```bash
docker compose -f docker-compose.yml -f docker-compose.observability.yml up -d
```

### Локальная сборка

```bash
./mvnw clean verify
```

## 🔗 Экосистема FitFlow

| Репозиторий | Роль |
|---|---|
| [project-hub](https://github.com/Maru3022/project-hub) | Архитектурная карта |
| [API_Gateway](https://github.com/Maru3022/API_Gateway) | Входной шлюз |
| [Eureka-server](https://github.com/Maru3022/Eureka-server) | Service discovery |
| [Saga-Orchestrator](https://github.com/Maru3022/Saga-Orchestrator) | Saga coordination |
| [Training-Servive](https://github.com/Maru3022/Training-Servive) | Тренировки и упражнения |
| [Trains-Service](https://github.com/Maru3022/Trains-Service) | Прогресс и статистика |
| [Training-Nutrition](https://github.com/Maru3022/Training-Nutrition) | Питание |
| [Training_Notification](https://github.com/Maru3022/Training_Notification) | Уведомления |
| [fitflow-local](https://github.com/Maru3022/fitflow-local) | Интеграционный runtime |

---

<p align="center"><sub>Recommendation Service · signals → ranking → personalized experience</sub></p>


## Текущая конфигурация сборки

| Параметр | Версия в текущем `main` |
|---|---|
| Java | 21 |
| Spring Boot | 4.1.4 |
| Spring Cloud | 2025.1.6 |

Источник истины для этих значений — `pom.xml` текущей ветки. Интеграционный runtime FitFlow может закреплять отдельный проверенный commit сервиса в `fitflow-local/runtime-manifest.json`; такой pin не меняет версию default branch этого репозитория.
