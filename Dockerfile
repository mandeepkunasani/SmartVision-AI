FROM eclipse-temurin:21-jdk

WORKDIR /app
COPY . .

# MySQL JDBC driver (same version run.sh downloads)
ADD https://repo1.maven.org/maven2/com/mysql/mysql-connector-j/8.4.0/mysql-connector-j-8.4.0.jar lib/mysql-connector-j-8.4.0.jar

RUN javac -encoding UTF-8 -d out src/*.java

# Render provides PORT; SmartVision reads it as SV_SERVER_PORT
CMD ["sh", "-c", "SV_SERVER_PORT=${PORT:-8080} exec java -Dfile.encoding=UTF-8 -cp 'out:lib/*' SmartVisionServer"]
