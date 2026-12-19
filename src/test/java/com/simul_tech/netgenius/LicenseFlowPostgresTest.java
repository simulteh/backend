package com.simul_tech.netgenius;

import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.context.SpringBootTest;

/** Repeat the licensing flows and concurrent requests on the CI PostgreSQL service. */
@EnabledIfEnvironmentVariable(named = "TEST_POSTGRES_URL", matches = "jdbc:postgresql:.*")
@SpringBootTest(properties = {
        "spring.datasource.url=${TEST_POSTGRES_URL}",
        "spring.datasource.username=${TEST_POSTGRES_USER:postgres}",
        "spring.datasource.password=${TEST_POSTGRES_PASSWORD:postgres}",
        "spring.datasource.driver-class-name=org.postgresql.Driver",
        "app.frontend-url=https://frontend.example.test"
})
class LicenseFlowPostgresTest extends LicenseFlowTest {
}
