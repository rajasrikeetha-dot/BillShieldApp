FROM eclipse-temurin:17-jdk
WORKDIR /app
COPY . .
ADD https://repo1.maven.org/maven2/org/postgresql/postgresql/42.7.4/postgresql-42.7.4.jar /app/lib/postgresql.jar
RUN javac -cp "lib/*" *.java
CMD ["java", "-cp", ".:lib/*", "Server"]