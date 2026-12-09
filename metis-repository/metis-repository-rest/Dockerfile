FROM eclipse-temurin:21-jre@sha256:6685f53f44eb3e4878625c6995e05384066e9d400df2eb18fcc7888740492ec7

ARG METIS_RUNTIME_ID=4004
RUN groupadd --gid "$METIS_RUNTIME_ID" metis \
    && useradd --uid "$METIS_RUNTIME_ID" --gid "$METIS_RUNTIME_ID" --create-home metis
COPY --chmod=0444 target/*.jar /app.jar

USER ${METIS_RUNTIME_ID}:${METIS_RUNTIME_ID}
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app.jar"]
