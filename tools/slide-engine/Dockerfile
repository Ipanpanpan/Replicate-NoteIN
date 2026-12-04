FROM ubuntu:24.04
ENV DEBIAN_FRONTEND=noninteractive \
    ANDROID_HOME=/opt/android-sdk \
    JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
RUN apt-get update && apt-get install -y --no-install-recommends \
    7zip ant ant-optional autoconf automake bison build-essential ca-certificates ccache curl flex git gperf junit4 \
    libfontconfig1-dev libkrb5-dev libnss3-dev libservlet-api-java libxml2-utils libxslt1-dev meson nasm ninja-build \
    openjdk-17-jdk-headless openjdk-21-jdk-headless patch pkg-config python3 python3-dev unzip xz-utils xsltproc zip \
    && rm -rf /var/lib/apt/lists/*
RUN mkdir -p /opt/android-sdk/cmdline-tools \
    && curl -fLSs https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip -o /tmp/sdk.zip \
    && unzip -q /tmp/sdk.zip -d /tmp/android-tools \
    && mv /tmp/android-tools/cmdline-tools /opt/android-sdk/cmdline-tools/latest \
    && rm /tmp/sdk.zip \
    && yes | /opt/android-sdk/cmdline-tools/latest/bin/sdkmanager --licenses >/dev/null \
    && /opt/android-sdk/cmdline-tools/latest/bin/sdkmanager \
       'platforms;android-36' 'build-tools;36.0.0' 'platform-tools' 'ndk;29.0.14206865'
ENV container=docker
COPY build-engine.sh /usr/local/bin/build-engine
COPY harden-engine.py /usr/local/bin/harden-engine.py
ENTRYPOINT ["bash", "/usr/local/bin/build-engine"]
