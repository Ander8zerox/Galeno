# Configuración de la API en SSM Parameter Store, bajo /galeno/prod/<VARIABLE>. Al desplegar, la EC2 lee todo ese
# camino y lo escribe como su archivo de entorno (/opt/galeno/desplegar.sh): cambiar un valor es aplicar Terraform
# y volver a desplegar, sin tocar la instancia. Parámetros estándar: sin costo.

locals {
  # Súbelas para rotar el secreto (la API lo toma en el siguiente despliegue)
  version_clave_bd = 1
  version_jwt      = 1
  version_origen   = 2 # 2: el log de acceso de Caddy lo guardó en claro el 2 de noviembre de 2026

  entorno_api = merge(
    {
      SPRING_PROFILES_ACTIVE       = "prod"
      AWS_REGION                   = var.region
      SPRING_DATASOURCE_URL        = "jdbc:mysql://${aws_db_instance.principal.endpoint}/galeno?sslMode=REQUIRED&connectionTimeZone=UTC&useUnicode=true&characterEncoding=utf8"
      SPRING_DATASOURCE_USERNAME   = aws_db_instance.principal.username
      APP_WEB_BASE_URL             = local.url_web
      APP_DOCUMENTOS_BUCKET        = aws_s3_bucket.documentos.bucket
      APP_CORREO_REMITENTE         = "Galenum <no-responder@${var.dominio}>"
      APP_CORREO_CONFIGURATION_SET = aws_sesv2_configuration_set.galeno.configuration_set_name
      APP_CORREO_COLA_EVENTOS      = aws_sqs_queue.correo_eventos.url
    },
    # SSM no acepta valores vacíos
    var.operadores_plataforma == "" ? {} : { APP_PLATAFORMA_OPERADORES = var.operadores_plataforma },
  )
}

resource "aws_ssm_parameter" "entorno" {
  for_each = local.entorno_api

  name  = "/galeno/prod/${each.key}"
  type  = "String"
  value = each.value
}

resource "aws_ssm_parameter" "clave_bd" {
  name             = "/galeno/prod/SPRING_DATASOURCE_PASSWORD"
  type             = "SecureString"
  value_wo         = ephemeral.random_password.bd.result
  value_wo_version = local.version_clave_bd
}

ephemeral "random_password" "jwt" {
  length  = 64
  special = false
}

resource "aws_ssm_parameter" "jwt" {
  name             = "/galeno/prod/APP_SECURITY_JWT_SECRET"
  type             = "SecureString"
  value_wo         = ephemeral.random_password.jwt.result
  value_wo_version = local.version_jwt
}

# Cifra los secretos de la verificación en dos pasos (identidad.CifradoMfa). A diferencia de los de arriba, NO se rota
# subiendo una versión: con otra clave los secretos guardados no se pueden descifrar y todos tendrían que configurar su
# app de nuevo (los operadores pueden restablecerla desde la consola). Por eso no tiene local de versión.
ephemeral "random_password" "mfa" {
  length  = 64
  special = false
}

resource "aws_ssm_parameter" "mfa" {
  name             = "/galeno/prod/APP_MFA_CLAVE"
  type             = "SecureString"
  value_wo         = ephemeral.random_password.mfa.result
  value_wo_version = 1
}

# Cifra las credenciales de servicios externos de cada consultorio (la clave de la API de Siigo, en
# shared.security.CifradoSecretos). Como la de MFA, NO se rota: con otra clave cada consultorio tendría que escribir de
# nuevo sus credenciales. Es otra clave para que rotar una no afecte lo cifrado con la otra. Sin este parámetro la API
# arranca igual, pero no deja conectar Siigo.
ephemeral "random_password" "cifrado" {
  length  = 64
  special = false
}

resource "aws_ssm_parameter" "cifrado" {
  name             = "/galeno/prod/APP_CIFRADO_CLAVE"
  type             = "SecureString"
  value_wo         = ephemeral.random_password.cifrado.result
  value_wo_version = 1
}

# Este sí queda en el estado: CloudFront lo necesita en claro para agregarlo como encabezado de origen.
# Para rotarlo sin cortar el servicio, ver "3a" en docs/aws-capa-1.md.
resource "random_password" "origen" {
  length  = 48
  special = false

  keepers = {
    version = local.version_origen
  }
}

resource "aws_ssm_parameter" "origen" {
  name             = "/galeno/prod/APP_WEB_ORIGEN_SECRETO"
  type             = "SecureString"
  value_wo         = random_password.origen.result
  value_wo_version = local.version_origen
}
