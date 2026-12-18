# The backup bucket's AWS settings

Used once, when the server is set up (docs: Production, "Set up the server", step 5).

- `upload-only-policy.json`: the policy for the server's backup key. It can upload to `daily/` and nothing else:
  it can't list, read, overwrite an older version away, or delete. Replace `BUCKET_NAME` first.
- `lifecycle.json`: S3 deletes each backup 30 days after upload. A replaced version is kept for 30 days more, so
  an upload under an existing name can't destroy a copy either.
