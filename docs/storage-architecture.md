# Архитектура FitFlow объектного хранилища

## Выбранная реализация

Для локальной и интеграционной среды используется SeaweedFS как S3-compatible endpoint.
SeaweedFS реализует контейнерный S3 API и не является MinIO.

## Почему не MinIO

- В актуальном Compose/runtime отсутствует зависимость или образ MinIO.
- Реальное интеграционное тестирование выполнено через SeaweedFS.
- Нельзя считать SeaweedFS или LocalStack MinIO.
- Решение по добавлению MinIO должно приниматься отдельно с учетом лицензирования,
  поддерживаемого образа и требований security.

## Контракт приложения

- Backend использует AWS SDK S3Client и S3-compatible protocol.
- Поддерживаются upload, download и delete object.
- Media keys имеют owner-scoped namespace.
- Повторный PUT идемпотентен по ключу.
- Повторный DELETE безопасен.
- Presigned URLs не являются обязательной частью текущего media API и не реализуются
  до явного проектного контракта.

## Проверки

- `S3ObjectStorageServiceIT` использует контейнерный SeaweedFS.
- Проверяются streaming upload/download/delete.
- Проверяется повторный PUT/DELETE.
- Проверяется owner isolation при удалении чужого media key.
