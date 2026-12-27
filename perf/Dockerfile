# ADR-0015: JMeter 5.6.3 chạy CLI, tải từ archive.apache.org và kiểm SHA-512 trước khi giải nén.
# Dựng: docker build -t bank-jmeter perf/   (chạy: xem perf/run.sh)
FROM eclipse-temurin:25-jre
ARG JMETER_VERSION=5.6.3
ENV JMETER_HOME=/opt/apache-jmeter-${JMETER_VERSION}
RUN set -eux; \
    apt-get update; apt-get install -y --no-install-recommends curl ca-certificates; \
    rm -rf /var/lib/apt/lists/*; \
    base="https://archive.apache.org/dist/jmeter/binaries/apache-jmeter-${JMETER_VERSION}.tgz"; \
    curl -fsSL -o /tmp/jmeter.tgz "$base"; \
    curl -fsSL -o /tmp/jmeter.tgz.sha512 "$base.sha512"; \
    expected="$(cut -d' ' -f1 /tmp/jmeter.tgz.sha512)"; \
    echo "$expected  /tmp/jmeter.tgz" | sha512sum -c -; \
    tar -xzf /tmp/jmeter.tgz -C /opt; \
    rm -f /tmp/jmeter.tgz /tmp/jmeter.tgz.sha512
RUN useradd --system --create-home jmeter
USER jmeter
ENV PATH="${JMETER_HOME}/bin:${PATH}"
WORKDIR /work
ENTRYPOINT ["jmeter"]
