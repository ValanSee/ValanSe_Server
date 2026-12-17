FROM eclipse-temurin:17-jdk-alpine

RUN addgroup -S spring && adduser -S spring -G spring

COPY ./build/libs/*SNAPSHOT.jar app.jar

USER spring

ENTRYPOINT ["java", "-jar", "app.jar"]
