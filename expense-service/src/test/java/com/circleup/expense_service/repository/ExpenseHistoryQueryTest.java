package com.circleup.expense_service.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.hibernate.SessionFactory;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.query.SemanticException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;

import com.circleup.expense_service.model.Expense;
import com.circleup.expense_service.model.ExpenseShare;

/**
 * Checks the hand-written group history query against the entity model with Hibernate's own
 * parser, without any database (no connection is opened). The order it produces on real
 * PostgreSQL is covered by PersistenceIntegrationTest, which needs Docker.
 */
class ExpenseHistoryQueryTest {

    private static StandardServiceRegistry registry;
    private static SessionFactory sessionFactory;

    @BeforeAll
    static void bootHibernateWithoutADatabase() {
        registry = new StandardServiceRegistryBuilder()
                .applySetting("hibernate.dialect", "org.hibernate.dialect.PostgreSQLDialect")
                .applySetting("hibernate.boot.allow_jdbc_metadata_access", "false")
                .applySetting("hibernate.hbm2ddl.auto", "none")
                .build();
        sessionFactory = new MetadataSources(registry)
                .addAnnotatedClass(Expense.class)
                .addAnnotatedClass(ExpenseShare.class)
                .buildMetadata()
                .buildSessionFactory();
    }

    @AfterAll
    static void close() {
        sessionFactory.close();
        StandardServiceRegistryBuilder.destroy(registry);
    }

    private static Query historyQuery() throws NoSuchMethodException {
        return ExpenseRepository.class.getMethod("findGroupHistory", String.class, Pageable.class)
                .getAnnotation(Query.class);
    }

    @Test
    void orderIsExpenseDateNewestFirstUndatedLastThenCreatedAtNewestFirst() throws Exception {
        assertThat(historyQuery().value())
                .endsWith("ORDER BY e.expenseDate DESC NULLS LAST, e.createdAt DESC, e.expenseId ASC");
    }

    @Test
    void historyAndCountQueriesAreValidAgainstTheEntities() throws Exception {
        Query query = historyQuery();
        try (var session = sessionFactory.openSession()) {
            assertThatCode(() -> session.createSelectionQuery(query.value(), Expense.class))
                    .doesNotThrowAnyException();
            assertThatCode(() -> session.createSelectionQuery(query.countQuery(), Long.class))
                    .doesNotThrowAnyException();
        }
    }

    // proves the check above is real: Hibernate rejects a property the entity does not have
    @Test
    void aMisspelledPropertyIsRejected() {
        try (var session = sessionFactory.openSession()) {
            assertThatThrownBy(() -> session.createSelectionQuery(
                    "SELECT e FROM Expense e ORDER BY e.expenseDay DESC NULLS LAST", Expense.class))
                    .isInstanceOf(SemanticException.class)
                    .hasMessageContaining("expenseDay");
        }
    }
}
