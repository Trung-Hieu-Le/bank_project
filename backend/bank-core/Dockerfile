# Build jar trước: ./mvnw -f backend/pom.xml verify  (xem backend/README.md)
# Build image (chạy ở thư mục gốc dự án):
#   docker build -f backend/bank-core/Dockerfile -t bank-core:dev backend/bank-core
FROM eclipse-temurin:25-jre
WORKDIR /app
COPY target/bank-core-0.0.1-SNAPSHOT.jar app.jar
RUN useradd --system --uid 10001 app
USER app
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
