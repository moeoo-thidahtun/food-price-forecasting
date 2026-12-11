# Build the Spring Boot application using the existing Maven Wrapper.
FROM eclipse-temurin:21-jdk-jammy AS build

WORKDIR /build

COPY .mvn/ .mvn/
COPY mvnw pom.xml ./

# Handle Windows line endings and make the Linux wrapper executable.
RUN sed -i 's/\r$//' mvnw \
    && chmod +x mvnw

COPY src/main/ src/main/

# Building the image must not require PostgreSQL or FastAPI.
RUN ./mvnw -B -ntp -Dmaven.test.skip=true package


# Run the packaged application with Java 21.
FROM eclipse-temurin:21-jre-jammy AS runtime

WORKDIR /app

# Run as a non-root user with writable raw dataset directories.
RUN groupadd --system app \
    && useradd --system --gid app --no-create-home app \
    && mkdir -p /app/data/wfp /app/data/external \
    && chown -R app:app /app/data

COPY --from=build /build/target/*.jar /app/app.jar

USER app

EXPOSE 8080

# Docker Compose will attach a named volume here in Step 5.6.
VOLUME ["/app/data"]

ENTRYPOINT ["java", "-jar", "/app/app.jar"]

