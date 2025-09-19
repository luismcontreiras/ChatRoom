#!/usr/bin/env bash
set -e

# Change these if you like
KEYPASS="password"
STOREPASS="password"
VALIDITY_DAYS=365
SERVER_ALIAS="server"
CN="localhost"

# 1) Generate a self‑signed server keypair in a JKS keystore
keytool -genkeypair \
  -alias ${SERVER_ALIAS} \
  -keyalg RSA \
  -keysize 2048 \
  -dname "CN=${CN}" \
  -validity ${VALIDITY_DAYS} \
  -keystore server.keystore \
  -storepass ${STOREPASS} \
  -keypass ${KEYPASS}

# 2) Export the server certificate
keytool -exportcert \
  -alias ${SERVER_ALIAS} \
  -file server.crt \
  -keystore server.keystore \
  -storepass ${STOREPASS}

# 3) Import the server certificate into the client truststore
keytool -importcert \
  -alias ${SERVER_ALIAS} \
  -file server.crt \
  -keystore client.truststore \
  -storepass ${STOREPASS} \
  -noprompt

echo "Generated server.keystore and client.truststore"
