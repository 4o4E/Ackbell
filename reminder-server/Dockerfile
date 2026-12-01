FROM eclipse-temurin:17-jre-jammy
WORKDIR /opt/ackbell
COPY lib/ lib/
ENV CHRONOS_DATA_DIR=/data
USER 1000:1000
EXPOSE 8080
ENTRYPOINT ["java", "-cp", "lib/*", "chronos.reminders.server.MainKt"]
