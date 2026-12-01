```dockerfile
FROM maven:3.10-eclipse-temurin-25 AS build

WORKDIR /project

COPY backend/pom.xml backend/pom.xml
COPY backend/src backend/src
COPY frontend frontend

WORKDIR /project/backend

RUN mvn clean package dependency:copy-dependencies -DincludeScope=runtime

FROM eclipse-temurin:25-jre-noble

WORKDIR /app

COPY --from=build /project/backend/target/classes /app/classes
COPY --from=build /project/backend/target/dependency /app/lib
COPY frontend /app/frontend

ENV FRONTEND_DIR=/app/frontend

EXPOSE 8080

CMD ["java", "-cp", "/app/classes:/app/lib/*", "com.librarymanagement.LibraryServer"]
```