# openjdk:17-ea-11(JDK 17 출시 전 early-access 빌드)는 공식 이미지 지원이 끝나 apt 저장소가 폐기됨 → Temurin JRE로 교체
FROM eclipse-temurin:17-jre

# Install curl
RUN apt-get update && apt-get install -y curl && apt-get clean

VOLUME /tmp
COPY build/libs/apigateway-service-0.0.1-SNAPSHOT.jar apigateway-service.jar
ENTRYPOINT ["java", "-jar", "apigateway-service.jar"]