#!/usr/bin/env bash
# Genera una CA propia y el certificado SSL del gateway firmado por ella (keytool del JDK, sin sudo).
# IceSSL exige que el certificado del servidor se encadene a un ancla de confianza: un autofirmado de hoja no sirve.
# Uso: scripts/generar-certificados.sh [IP del PC del nodo 5] ...   (se agregan como SAN)
# Salida en $AMI_HOME/certificados (por defecto ~/ami_miguel/certificados), que es donde los nodos los buscan:
# servidor.p12 (solo nodo 5) y confianza.p12 (nodo 5 y todos los clientes). AMI_CERT_DIR cambia la carpeta.
set -euo pipefail
DIR="${AMI_CERT_DIR:-${AMI_HOME:-$HOME/ami_miguel}/certificados}"; CLAVE="${AMI_SSL_CLAVE:-ami-clave-ssl}"
mkdir -p "$DIR"; cd "$DIR"
SAN="dns:localhost,ip:127.0.0.1"
for h in "$@"; do SAN="$SAN,ip:$h"; done
rm -f ca.p12 ca.crt servidor.p12 servidor.csr servidor.crt confianza.p12
keytool -genkeypair -alias ami-ca -keyalg RSA -keysize 2048 -validity 730 -storetype PKCS12 -keystore ca.p12 \
  -storepass "$CLAVE" -dname "CN=AMI CA,O=Icesi,C=CO" -ext bc:c -ext ku:c=keyCertSign,cRLSign
keytool -exportcert -alias ami-ca -keystore ca.p12 -storepass "$CLAVE" -rfc -file ca.crt
keytool -genkeypair -alias ami-gateway -keyalg RSA -keysize 2048 -validity 365 -storetype PKCS12 \
  -keystore servidor.p12 -storepass "$CLAVE" -dname "CN=ami-gateway,O=Icesi,C=CO"
keytool -certreq -alias ami-gateway -keystore servidor.p12 -storepass "$CLAVE" -file servidor.csr
keytool -gencert -alias ami-ca -keystore ca.p12 -storepass "$CLAVE" -infile servidor.csr -outfile servidor.crt \
  -rfc -validity 365 -ext "SAN=$SAN" -ext eku=serverAuth -ext ku:c=digitalSignature,keyEncipherment
keytool -importcert -noprompt -alias ami-ca -file ca.crt -keystore servidor.p12 -storepass "$CLAVE"
keytool -importcert -noprompt -alias ami-gateway -file servidor.crt -keystore servidor.p12 -storepass "$CLAVE"
keytool -importcert -noprompt -alias ami-ca -file ca.crt -storetype PKCS12 -keystore confianza.p12 -storepass "$CLAVE"
rm -f servidor.csr
echo "Listo en $(pwd): servidor.p12 va al nodo 5; confianza.p12 a cada cliente y al nodo 5. Guarde ca.p12 aparte."
