# syntax=docker/dockerfile:1
#
# Uma imagem por serviço, escolhida pelo build arg SERVICE (gateway | upstream).
# No compose: build: { context: ./backend, args: { SERVICE: gateway } }

# Estágio de build: JDK + Maven Wrapper. Não precisa de JDK nem Maven no host.
FROM eclipse-temurin:25-jdk AS build
ARG SERVICE
WORKDIR /src
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
COPY gateway/pom.xml gateway/
COPY upstream/pom.xml upstream/
COPY gateway/src/ gateway/src/
COPY upstream/src/ upstream/src/
# -pl: só o módulo pedido. O cache do ~/.m2 sobrevive entre builds.
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B -q -DskipTests -pl ${SERVICE} -am package \
    && cp ${SERVICE}/target/${SERVICE}-*.jar /src/app.jar

# Estágio de execução: só o JRE e o jar.
FROM eclipse-temurin:25-jre
WORKDIR /app
COPY --from=build /src/app.jar app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
