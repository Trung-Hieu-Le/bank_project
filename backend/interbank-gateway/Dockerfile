# Build jar trước: ./mvnw -f backend/pom.xml verify
#   docker build -f backend/interbank-gateway/Dockerfile -t interbank-gateway:dev backend/interbank-gateway
FROM eclipse-temurin:25-jre
WORKDIR /app
COPY target/interbank-gateway-0.0.1-SNAPSHOT.jar app.jar
RUN useradd --system --uid 10001 app
USER app
EXPOSE 8082
# Image JRE không có curl/wget nên dùng /dev/tcp của bash.
HEALTHCHECK --interval=10s --timeout=3s --start-period=30s --retries=5 \
  CMD ["bash", "-c", "exec 3<>/dev/tcp/127.0.0.1/${SERVER_PORT:-8082} && printf 'GET /actuator/health HTTP/1.0\\r\\n\\r\\n' >&3 && grep -q '\"UP\"' <&3"]
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
