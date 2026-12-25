<div align="center">

# 🤖 Recommendation Service

**Персональная лента, социальный граф и семантический поиск FitFlow**

[![Java](https://img.shields.io/badge/Java-21-orange?logo=openjdk)](https://openjdk.org/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.1.3-brightgreen?logo=springboot)](https://spring.io/projects/spring-boot)
[![Spring Cloud](https://img.shields.io/badge/Spring%20Cloud-2025.1.5-6DB33F?logo=spring)](https://spring.io/projects/spring-cloud)
[![Spring AI](https://img.shields.io/badge/Spring%20AI-2.0.3-412991?logo=openai)](https://spring.io/projects/spring-ai)
[![Elasticsearch](https://img.shields.io/badge/Elasticsearch-vector%20%2B%20text-005571?logo=elasticsearch)](https://www.elastic.co/elasticsearch)
[![Redis](https://img.shields.io/badge/Redis-cache-DC382D?logo=redis)](https://redis.io/)
[![CI](https://github.com/Maru3022/Recommendation-Service/actions/workflows/main.yml/badge.svg?branch=security%2Fupgrade-vulnerable-dependencies)](https://github.com/Maru3022/Recommendation-Service/actions/workflows/main.yml)
[![Security](https://github.com/Maru3022/Recommendation-Service/actions/workflows/security.yml/badge.svg?branch=security%2Fupgrade-vulnerable-dependencies)](https://github.com/Maru3022/Recommendation-Service/actions/workflows/security.yml)

[FitFlow architecture](https://github.com/Maru3022/project-hub) · [Actions](https://github.com/Maru3022/Recommendation-Service/actions) · [Открытый PR](https://github.com/Maru3022/Recommendation-Service/pull/22)

</div>

---

## Навигация

- [Возможности](#-возможности)
- [Поток рекомендаций](#-поток-рекомендаций)
- [AI и приватность](#-ai-и-приватность)
- [API](#-api)
- [Observability](#-observability)
- [Локальный запуск](#-локальный-запуск)

## 🎯 Возможности

Recommendation Service объединяет несколько сценариев работы с пользовательским контентом:

- Персональная и following-лента.
- Trending-раздел на основе активности.
- Социальный граф: подписки и подписчики.
- Учёт реакций пользователя и истории взаимодействий.
- Семантический поиск по тексту, тегам и категориям с Elasticsearch.
- Redis-кэширование вычисляемых результатов.
- Реакция на доменные события Kafka.

## 🧠 Поток рекомендаций

~~~mermaid
flowchart TD
    Request[Feed request] --> Candidates[Candidate generation]
    Candidates --> Social[Social candidates]
    Candidates --> Collaborative[Collaborative candidates]
    Candidates --> Content[Content-based candidates]
    Candidates --> Trending[Trending candidates]
    Social --> Merge[Deduplicate and rank]
    Collaborative --> Merge
    Content --> Merge
    Trending --> Merge
    Merge --> Feed[Personalized feed]
    Feed --> Cache[(Redis cache)]
    Search[Semantic search request] --> ES[(Elasticsearch)]
    ES --> Explain[Optional AI explanation]
~~~

Ранжирование объединяет социальные, collaborative, content-based и trending-сигналы с учётом свежести контента. Точные веса и пороги следует читать из активной конфигурации, а не считать неизменной частью API-контракта.

## 🔐 AI и приватность

**Внешняя AI-обработка выключена по умолчанию.** При выключенной настройке сервис остаётся работоспособным и использует Elasticsearch full-text search без обращения к внешнему AI-провайдеру.

Включение внешней обработки требует явного флага **FITFLOW_AI_EXTERNAL_PROCESSING_ENABLED=true** и **OPENAI_API_KEY**. Политика интеграции в текущей ветке предусматривает:
- отправку пользовательских запросов на embedding только после явного включения;
- внешнюю обработку контента только для публикаций с публичной видимостью;
- исключение содержимого PRIVATE и FOLLOWERS_ONLY из внешней AI-обработки;
- информирование пользователей и получение необходимых согласий до включения.

## 🔌 API

| Группа | Примеры | Назначение |
|---|---|---|
| Feed | **/api/v1/feed/personalized**, **/following**, **/trending** | Персональная, подписочная и трендовая лента |
| Posts | **/api/v1/posts** | Создание, просмотр и удаление публикаций |
| Actions | **/api/v1/posts/{postId}/actions**, **/api/v1/feed/action** | Реакции пользователя |
| Social | **/api/v1/social/{userId}/follow/{targetId}** | Подписки и подписчики |
| Semantic | **/api/v1/semantic/search** | Семантический поиск и AI-объяснение при включённой интеграции |
| Operations | **/actuator/health**, **/actuator/prometheus** | Health и метрики |

Полная спецификация формируется springdoc/OpenAPI и должна считаться актуальным контрактом для клиентов.

## 📊 Observability

Сервис включает метрики и structured logging. Отдельный compose overlay поднимает observability-инфраструктуру:

~~~bash
docker compose -f docker-compose.yml -f docker-compose.observability.yml up -d
~~~

| Компонент | Роль |
|---|---|
| Prometheus | Сбор метрик приложения |
| Grafana | Дашборды сервиса и логов |
| Loki + Promtail | Централизованный сбор логов |
| Correlation ID | Поиск связанных событий по запросу |

## 🚀 Локальный запуск

**Требования:** JDK 21, Docker, Maven Wrapper. Для полного сценария нужны PostgreSQL, Redis, Elasticsearch и Kafka. AI-функции требуют отдельный OpenAI API key и остаются необязательными.

~~~bash
git clone https://github.com/Maru3022/Recommendation-Service.git
cd Recommendation-Service

# Скопировать шаблон окружения и заполнить локальные параметры
cp .env.example .env

# Собрать и проверить приложение
./mvnw clean verify

# Запустить compose-сценарий
docker compose up -d
~~~

Типовой API-порт — **8026**. Проверка health: **http://localhost:8026/actuator/health**.

<details>
<summary><strong>Настройки внешней AI-интеграции</strong></summary>

~~~dotenv
FITFLOW_AI_EXTERNAL_PROCESSING_ENABLED=false
OPENAI_API_KEY=
~~~

Не включайте внешнюю обработку до согласования политики данных и получения необходимых согласий. Никогда не коммитьте настоящий API key.

</details>

## 🔗 FitFlow-компоненты

- [API Gateway](https://github.com/Maru3022/API_Gateway)
- [Eureka Server](https://github.com/Maru3022/Eureka-server)
- [Saga Orchestrator](https://github.com/Maru3022/Saga-Orchestrator)
- [Training Service](https://github.com/Maru3022/Training-Servive)
- [Trains Service](https://github.com/Maru3022/Trains-Service)
- [Nutrition Service](https://github.com/Maru3022/Training-Nutrition)
- [Notification Service](https://github.com/Maru3022/Training_Notification)
- [Локальная интеграционная среда](https://github.com/Maru3022/fitflow-local)

---

<sub>Recommendation Service · Hybrid feed · Elasticsearch · Optional external AI processing</sub>
