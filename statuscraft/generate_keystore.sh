#!/bin/sh
# Run inside Android Code Studio Terminal (inside statuscraft/) to generate a release keystore automatically.
set -e
APP_DIR=$(cd "$(dirname "$0")" && pwd)
KEYSTORE_FILE="$APP_DIR/release.keystore"
PROPS_FILE="$APP_DIR/keystore.properties"

if [ -f "$KEYSTORE_FILE" ]; then
  echo "release.keystore already exists at $KEYSTORE_FILE"
else
  PASS="statuscraft_$(date +%s)"
  keytool -genkeypair -v \
    -keystore "$KEYSTORE_FILE" \
    -alias statuscraft_release \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass "$PASS" -keypass "$PASS" \
    -dname "CN=StatusCraft Studio, OU=Mobile, O=StatusCraft, L=Local, ST=NA, C=US"

  cat > "$PROPS_FILE" <<EOF
storeFile=release.keystore
storePassword=$PASS
keyAlias=statuscraft_release
keyPassword=$PASS
EOF
  echo "Generated $KEYSTORE_FILE and $PROPS_FILE"
fi
echo "You can now build a release-signed APK in Android Code Studio (Build -> assembleRelease)."
