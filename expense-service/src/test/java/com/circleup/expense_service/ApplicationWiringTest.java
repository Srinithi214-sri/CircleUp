package com.circleup.expense_service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.circleup.expense_service.group.GroupServiceProperties;
import com.circleup.expense_service.repository.ExpenseRepository;
import com.circleup.expense_service.repository.SettlementRepository;
import com.circleup.expense_service.security.TestJwt;

/**
 * Starts the whole application context except the database (no DataSource, JPA or Flyway; the
 * repositories are mocks), so it runs without Docker and without touching any database. The
 * context starting at all shows every bean wires up; the tests check the configuration values.
 * Full start-up with a real, disposable database is PersistenceIntegrationTest.
 */
@SpringBootTest(properties = "spring.autoconfigure.exclude="
        + "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration,"
        + "org.springframework.boot.jdbc.autoconfigure.DataSourceTransactionManagerAutoConfiguration,"
        + "org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration,"
        + "org.springframework.boot.data.jpa.autoconfigure.DataJpaRepositoriesAutoConfiguration,"
        + "org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration")
class ApplicationWiringTest {

    @DynamicPropertySource
    static void jwtPublicKey(DynamicPropertyRegistry registry) {
        TestJwt.registerPublicKey(registry);
    }

    @MockitoBean
    private ExpenseRepository expenseRepository;

    @MockitoBean
    private SettlementRepository settlementRepository;

    @Autowired
    private GroupServiceProperties groupServiceProperties;

    @Autowired
    private Environment environment;

    @Test
    void groupServiceSettingsComeFromApplicationProperties() {
        // GROUP_SERVICE_URL is not set in tests, so the local default applies
        assertThat(groupServiceProperties.url()).isEqualTo("http://localhost:8082");
        assertThat(groupServiceProperties.connectTimeout()).isEqualTo(Duration.ofSeconds(2));
        assertThat(groupServiceProperties.readTimeout()).isEqualTo(Duration.ofSeconds(5));
    }

    @Test
    void openInViewIsOff() {
        assertThat(environment.getProperty("spring.jpa.open-in-view", Boolean.class)).isFalse();
    }
}
