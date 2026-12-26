# Customer AWS Document Storage

Customers can connect an existing private AWS S3 bucket and upload documents from
Console without sharing AWS access keys. This extends the existing document
storage, approval and indexing flow; LoomAI-managed storage and the advanced
S3-compatible connection remain available.

Implementation and live acceptance are tracked separately in
`verification-support/customer-aws-storage/README.md`. Source changes alone are
not proof of hosted availability.

## Customer Setup

1. Open the Kit's document storage setup, or Smart Brain Knowledge -> Documents.
   Choose **My AWS account**.
2. Enter the bucket owner's 12-digit account ID, existing bucket name, AWS
   commercial region and allowed folder. Choose whether Console may upload.
   A customer-managed KMS key ARN is optional under Advanced encryption.
3. Download the connection-specific permission template. Open AWS
   CloudFormation, create a stack by uploading that file and acknowledge its
   named IAM roles. The template creates permissions only, not a bucket.
4. Copy the read-only role ARN and, if uploads were chosen, the separate upload
   role ARN from the stack's Outputs into Console.
5. Confirm the small connection-test object when uploads are enabled, then
   choose **Check and connect AWS storage**. The probe is inside the allowed
   folder and is not indexed.
6. Upload documents, choose the purpose folder and bind the selected target.
   Prepare, preview, approve and index the selected files through the existing
   document workflow. Upload success is not indexing success or public approval.

Staging and production may share the same bucket and connection, with different
purpose folders. Promotion indexes the selected approved sources in the target;
it does not copy vectors or automatically approve every uploaded file.

## Access Boundaries

- Each connection has a LoomAI-generated external ID. Verification rejects a
  role that also accepts a missing or incorrect external ID. This follows
  [AWS third-party role guidance](https://docs.aws.amazon.com/IAM/latest/UserGuide/id_roles_common-scenarios_third-party.html).
- The backend verifies the bucket owner, bucket-level public access blocks,
  encryption and source access. It observes versioning without enabling it.
- Upload sessions permit one exact, immutable object key. Reader sessions permit
  listing and reading only the bound folder, including explicitly requested
  object versions. Neither session permits bucket or IAM administration.
- AWS session policies intersect with the customer's role policy; a broad role
  cannot widen the runtime's supplied read-only session policy. See
  [AssumeRole session policies](https://docs.aws.amazon.com/STS/latest/APIReference/API_AssumeRole.html).
- Runtime configuration contains only a target-scoped reader callback and opaque
  token, never the uploader's credentials or LoomAI's AWS storage key.
- The callback checks current deployment ownership, target, lifecycle exclusion,
  binding token, bucket, region, account, folder and READY connection before
  issuing a short-lived reader session. A Console login does not authorize it.
- The runtime refreshes within four minutes, or earlier near session expiry.
  Renewal failure stops access; it does not fall back to another AWS identity.
  Redirects do not receive its token.
- Disconnect blocks uploads and new reader sessions. AWS credentials already
  issued can remain usable until their expiry. Disconnect never deletes the
  customer's bucket, documents, vectors or conversations.

## Platform Configuration

The new flow is off unless all these server-side settings are configured:

```text
LOOMAI_CUSTOMER_AWS_STORAGE_ENABLED=true
LOOMAI_CUSTOMER_AWS_PRINCIPAL_ARN=<trusted LoomAI IAM user or role ARN>
LOOMAI_CUSTOMER_AWS_READER_BASE_URL=<public HTTPS backend origin>
```

The provider currently uses the existing backend-only hosted-storage AWS
credentials. Its actual caller must match the configured principal. IAM role
sessions are checked against their account and role name, not an arbitrary STS
session ARN supplied by the customer.

The LoomAI principal also needs an identity policy allowing `sts:AssumeRole` for
the intended customer reader and uploader roles. A customer's role trust alone
does not supply cross-account caller permission. Configure this once in LoomAI's
AWS account; never ask customers for LoomAI's keys or give the backend IAM
administration merely to connect their bucket. Scope production permission to
the supported role namespace and external-ID condition; qualify exact test ARNs
before broadening a sender policy.

New role-backed releases require the runtime capability
`customer-aws-document-role-reader-v1`. Static-key and existing managed bindings
do not require that capability. Existing deployments are not automatically
upgraded or rebound. The frozen release records reader-secret revisions, not
their values. Identical binding replay retains its token; a different source or
folder uses a new binding token.

## Current Scope

The wizard uses the existing LoomAI-hosted and Kit document-storage surface.
Customer-hosted Docker exports continue their separately qualified local
read-only S3 credentials or mounted-folder setup; role-backed AWS export
registration has not been added. Do not claim that downloading an old export
switches its immutable storage contract to this connection.

The generated template supports SSE-S3 and an explicitly selected customer KMS
key. KMS deployments also need a compatible key policy; template support alone
is not evidence of a live KMS qualification. China and GovCloud partitions are
not supported by this flow.

Storage requests and test objects use the customer's existing S3 account and
billing. No server or bucket is provisioned by this connection. For production,
agree access logging, CloudTrail data events and CloudWatch monitoring with the
customer, including their additional storage and event costs; do not enable
billable logging as an unapproved side effect of connection testing.
