package dev.systemdesign.shortener;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.testcontainers.containers.GenericContainer;

/** Postgres e Redis de verdade, como no docker-compose.yml. Dividido pelas classes de {@link ApiTestSupport}. */
@TestConfiguration(proxyBeanMethods = false)
@Import(PostgresContainerConfiguration.class)
class TestcontainersConfiguration {

	@Bean
	@ServiceConnection(name = "redis")
	GenericContainer<?> redisContainer() {
		return RedisContainers.create("64mb", "allkeys-lru");
	}

}
