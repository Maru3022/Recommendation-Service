# Object storage configuration

The media API uses the local filesystem by default. Set `FITFLOW_STORAGE_TYPE=s3`
to select the AWS SDK S3 adapter or an S3-compatible service.

Required configuration:

- `FITFLOW_S3_BUCKET`: an existing bucket provisioned outside the application.
- `FITFLOW_S3_REGION`: AWS region (defaults to `us-east-1`).
- `FITFLOW_S3_ENDPOINT`: optional endpoint override for S3-compatible services.
- `FITFLOW_S3_ACCESS_KEY` and `FITFLOW_S3_SECRET_KEY`: optional static credentials.
  When both are blank, the AWS SDK default credential provider chain is used.
- `FITFLOW_S3_PATH_STYLE=true`: set for S3-compatible providers that require path-style addressing.

The application does not create or delete buckets and does not change bucket lifecycle
policies. Provision bucket access and lifecycle rules through the cloud/IaC layer.

S3 object keys include a one-way SHA-256 owner identifier and the media visibility.
Public objects may be downloaded anonymously. Private objects require the matching
verified user identity or an ADMIN role. Unknown/legacy object keys fail closed.
Uploads and deletes remain owner-scoped. The response never exposes the S3 endpoint
or bucket credentials.
