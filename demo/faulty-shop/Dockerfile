# Built by docker compose from the repository root after ./mvnw package.
FROM eclipse-temurin:21-jre
WORKDIR /app
COPY demo/faulty-shop/target/faulty-shop-*.jar /app/faulty-shop.jar
ENV LOG_DIR=/app/logs
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/faulty-shop.jar"]
