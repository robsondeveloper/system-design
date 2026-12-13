# syntax=docker/dockerfile:1

# Estágio de build: JDK + Maven Wrapper. Não precisa de JDK nem Maven no host.
FROM eclipse-temurin:25-jdk AS build
WORKDIR /src
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
COPY src/ src/
# O cache do ~/.m2 sobrevive entre builds: só o primeiro baixa as dependências.
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B -q -DskipTests package \
    && cp target/shortener-*.jar /src/app.jar

# Estágio de execução: só o JRE e o jar.
FROM eclipse-temurin:25-jre
WORKDIR /app
COPY --from=build /src/app.jar app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
