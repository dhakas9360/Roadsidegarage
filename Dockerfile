FROM eclipse-temurin:21-jdk AS build
WORKDIR /app

# Download from Google's copy of Maven Central: Central answers 429 Too Many Requests when the hosting
# provider's shared address has downloaded too much, and then the deploy fails.
ENV MVNW_REPOURL=https://maven-central.storage-download.googleapis.com/maven2
COPY mvnw pom.xml ./
COPY .mvn .mvn
# Build once without the code: this downloads just the libraries the real build needs, and Docker keeps
# them until pom.xml changes. (dependency:go-offline downloads far more, yet the build still misses some.)
RUN chmod +x mvnw && ./mvnw -B -s .mvn/docker-settings.xml package -DskipTests -Dspring-boot.repackage.skip=true && rm -rf target

COPY src src
RUN ./mvnw -B -s .mvn/docker-settings.xml package -DskipTests

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /app/target/*.jar app.jar

EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
