# Builds and tests the app on Linux: JDK 21, git (the version comes from the tags) and the Android command-line tools. The SDK itself lives in a mounted folder (/sdk), so
# Gradle's downloads of platforms and build-tools are kept between runs. See build.sh.
FROM eclipse-temurin:21-jdk
ARG TOOLS=commandlinetools-linux-17093898_latest.zip
RUN apt-get update && apt-get install -y --no-install-recommends unzip git && rm -rf /var/lib/apt/lists/* \
 && mkdir -p /opt/cmdline-tools \
 && curl -fsSL -o /tmp/t.zip https://dl.google.com/android/repository/$TOOLS \
 && unzip -q /tmp/t.zip -d /opt/cmdline-tools && mv /opt/cmdline-tools/cmdline-tools /opt/cmdline-tools/latest \
 && rm /tmp/t.zip
ENV ANDROID_HOME=/sdk ANDROID_SDK_ROOT=/sdk GRADLE_USER_HOME=/gradle HOME=/tmp \
    PATH=/opt/cmdline-tools/latest/bin:/sdk/platform-tools:$PATH
