# Build jar trước: ./mvnw -f backend/pom.xml verify
#   docker build -f backend/napas-simulator/Dockerfile -t napas-simulator:dev backend/napas-simulator
FROM eclipse-temurin:25-jre
WORKDIR /app
COPY target/napas-simulator-0.0.1-SNAPSHOT.jar app.jar
RUN useradd --system --uid 10001 app
USER app
ENV SERVER_ADDRESS=0.0.0.0
EXPOSE 8083
# Image JRE không có curl/wget nên dùng /dev/tcp của bash.
HEALTHCHECK --interval=10s --timeout=3s --start-period=30s --retries=5 \
  CMD ["bash", "-c", "exec 3<>/dev/tcp/127.0.0.1/${SERVER_PORT:-8083} && printf 'GET /actuator/health HTTP/1.0\\r\\n\\r\\n' >&3 && grep -q '\"UP\"' <&3"]
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
