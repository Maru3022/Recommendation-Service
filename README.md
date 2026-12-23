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

Префикс API — /api/v1.

### Feed

| Метод | Endpoint | Назначение |
|---|---|---|
| GET | /feed/personalized?userId=&page=&size= | Персональная лента |
| GET | /feed/following?userId=&page=&size= | Лента подписок |
| GET | /feed/trending?page=&size= | Популярные публикации |
| GET | /feed/collaborative?userId=&limit= | Collaborative candidates |
| GET | /feed/content-based?userId=&limit= | Content-based candidates |
| GET | /feed/social?userId=&limit= | Social candidates |
| POST | /feed/action | Зафиксировать действие пользователя |
| POST | /feed/invalidate?userId= | Сбросить кэш ленты |

### Posts и social graph

| Метод | Endpoint | Назначение |
|---|---|---|
| POST | /posts | Создать публикацию |
| GET | /posts/{postId} | Получить публикацию |
| GET | /posts/author/{authorId} | Публикации автора |
| DELETE | /posts/{postId} | Удалить свою публикацию |
| POST | /posts/{postId}/actions | Зафиксировать действие над публикацией |
| GET | /posts/{userId}/history | История действий пользователя |
| POST | /social/{userId}/follow/{targetId} | Подписаться |
| DELETE | /social/{userId}/follow/{targetId} | Отписаться |
| GET | /social/{userId}/following | Список подписок |
| GET | /social/{userId}/followers | Список подписчиков |

### Semantic search и диагностика

| Метод | Endpoint | Назначение |
|---|---|---|
| POST | /semantic/search | Семантический поиск |
| GET | /swagger-ui.html | Swagger UI |
| GET | /actuator/health | Health check |
| GET | /actuator/prometheus | Метрики |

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

Java 21 · Spring Boot 3.4.2 · Spring AI · Spring Data JPA · PostgreSQL · Redis · Elasticsearch · Spring Kafka · Netflix Eureka Client · Resilience4j · Prometheus · Grafana · Loki · Docker · Kubernetes · Kustomize.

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
