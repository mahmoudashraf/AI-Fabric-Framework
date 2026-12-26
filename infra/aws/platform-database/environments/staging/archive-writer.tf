# No keys in state. Issue the key once through the private staging operator.
resource "aws_iam_user" "archive_writer" {
  count = var.archived_staging ? 1 : 0
  name  = "loomai-staging-control-archive-writer"

  lifecycle {
    prevent_destroy = true
  }
}

resource "aws_iam_user_policy" "archive_writer" {
  count = var.archived_staging ? 1 : 0
  name  = "write-fresh-encrypted-archives"
  user  = aws_iam_user.archive_writer[0].name
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect = "Allow"
      Action = "s3:PutObject"
      Resource = [for name in ["platform", "operations"] :
        "arn:aws:s3:::${module.control.connection.archive}/backups/${name}/*.gpg"
      ]
      Condition = {
        Bool      = { "aws:SecureTransport" = "true" }
        IpAddress = { "aws:SourceIp" = "192.0.2.21/32" }
        StringEquals = {
          "s3:x-amz-server-side-encryption" = "AES256"
          "s3:if-none-match"                = "*"
        }
      }
    }]
  })
}
