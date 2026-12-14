package com.opencrm.pricing.rule;

import com.opencrm.pricing.ruleset.RuleSet;
import com.opencrm.pricing.ruleset.RuleSetRepository;
import com.opencrm.pricing.ruleset.RuleSetService;
import com.opencrm.pricing.ruleset.RuleSetMapper;
import org.flywaydb.core.Flyway;
import org.hibernate.SessionFactory;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("integration")
@Testcontainers
class RuleLibraryIntegrationTest {
    @Container
    static final PostgreSQLContainer<?> DB = new PostgreSQLContainer<>("postgres:16-alpine")
            .withCreateContainerCmdModifier(cmd -> cmd.getHostConfig().withMemory(256L * 1024 * 1024));
    private static SessionFactory sessions;
    private static final LocalDate DAY = LocalDate.of(2026, 1, 1);
    private static final PageRequest PAGE = PageRequest.of(0, 20);

    @BeforeAll
    static void migrate() {
        Flyway.configure().dataSource(DB.getJdbcUrl(), DB.getUsername(), DB.getPassword())
                .schemas("pricing").defaultSchema("pricing").locations("classpath:db/migration").load().migrate();
        sessions = new Configuration().addAnnotatedClass(Rule.class).addAnnotatedClass(RuleSet.class)
                .setProperty("hibernate.connection.url", DB.getJdbcUrl())
                .setProperty("hibernate.connection.username", DB.getUsername())
                .setProperty("hibernate.connection.password", DB.getPassword())
                .setProperty("hibernate.default_schema", "pricing")
                .setProperty("hibernate.connection.pool_size", "2")
                .buildSessionFactory();
    }

    @AfterAll
    static void close() {
        if (sessions != null) sessions.close();
    }

    @Test
    void actualMigratedSeedsAreReviewedAndNamedSeatRequiresLinePricing() {
        try (var session = sessions.openSession()) {
            var factory = new JpaRepositoryFactory(session);
            var rules = factory.getRepository(RuleRepository.class);
            var sets = factory.getRepository(RuleSetRepository.class);
            var service = new RuleService(rules, sets, null, null, null);
            var all = service.library(null, null, null, null, null, null, null, DAY, PAGE);
            assertThat(all.getContent()).hasSize(11).allMatch(RuleLibraryEntryDto::isSummaryReviewed);
            var named = service.library("12%", RuleStatus.ACTIVE, RuleType.PRICING, null, RuleReadiness.NOT_READY, null, null, DAY, PAGE);
            assertThat(named.getContent()).singleElement().satisfies(row -> {
                assertThat(row.getTemplateId()).isEqualTo("rule-001");
                assertThat(row.getReadyRulesInSet()).isEqualTo(7);
                assertThat(row.getReadinessReason()).contains("opencrm.pricing.line-rules.enabled");
                assertThat(row.getStage()).isEqualTo("LINE");
                assertThat(row.getOwner()).isEqualTo("Pricing Operations");
                assertThat(row.getEffectiveDate()).isEqualTo(DAY);
                assertThat(row.getApplicability()).containsExactly("SAAS_SEAT_NAMED");
            });
            assertThat(service.library("500", null, null, null, null, "saas seat named", "pricing", DAY, PAGE)
                    .getContent()).extracting(RuleLibraryEntryDto::getTemplateId).containsExactly("rule-001");
            assertThat(service.library(null, null, null, null, null, null, null, DAY.minusDays(1), PAGE)
                    .getContent()).isEmpty();
            var blocked = service.library(null, RuleStatus.ACTIVE, RuleType.PRICING, null, RuleReadiness.NOT_READY,
                    null, null, DAY, PageRequest.of(1, 1));
            assertThat(blocked.getTotalElements()).isEqualTo(3);
            assertThat(blocked.getDistinctRuleSetCount()).isEqualTo(1);
            assertThat(blocked.getTotalPages()).isEqualTo(3);
            assertThat(blocked.getContent()).singleElement().satisfies(row ->
                    assertThat(row.getReadiness()).isEqualTo(RuleReadiness.NOT_READY));
            var setService = new RuleSetService(sets, Mappers.getMapper(RuleSetMapper.class), rules);
            assertThat(setService.list(PAGE, null).getContent()).singleElement().satisfies(set -> {
                assertThat(set.getRulesInSet()).isEqualTo(11);
                assertThat(set.getActiveRulesInSet()).isEqualTo(10);
                assertThat(set.getReadyRulesInSet()).isEqualTo(7);
            });
            service.linesEnabled = true;
            assertThat(service.library("12%", null, null, null, RuleReadiness.READY, null, null, DAY, PAGE)
                    .getContent()).singleElement().satisfies(row -> {
                assertThat(row.getTemplateId()).isEqualTo("rule-001");
                assertThat(row.getReadyRulesInSet()).isEqualTo(10);
            });
        }
    }

    @Test
    void scopedSearchAndReadinessUseCurrentContentAndInclusiveSetDates() {
        try (var session = sessions.openSession()) {
            var txn = session.beginTransaction();
            try {
                var factory = new JpaRepositoryFactory(session);
                var rules = factory.getRepository(RuleRepository.class);
                var sets = factory.getRepository(RuleSetRepository.class);
                var service = new RuleService(rules, sets, null, null, null);
                var core = sets.findByUuidAndDeletedFalse("rs-default-001").orElseThrow();
                core.setExpirationDate(DAY);
                var named = rules.findByRuleSetIdAndDeletedFalse(core.getId()).stream()
                        .filter(r -> "rule-001".equals(r.getUuid())).findFirst().orElseThrow();
                named.setContent(SeededRuleCatalog.normalize(named.getContent()).replace("\n", "\r\n"));
                session.flush();
                assertThat(service.library("12%", null, null, null, RuleReadiness.NOT_READY, null, null, DAY, PAGE)
                        .getTotalElements()).isEqualTo(1);
                assertThat(service.library(null, null, null, null, null, null, null, DAY.plusDays(1), PAGE)
                        .getTotalElements()).isZero();
                named.setContent(named.getContent().replace("0.12", "0.19"));
                session.flush();
                assertThat(service.library("12%", null, null, null, null, null, null, DAY, PAGE)
                        .getTotalElements()).isZero();
                assertThat(service.library(null, null, null, null, null, "SAAS_SEAT_NAMED", null, DAY, PAGE)
                        .getTotalElements()).isZero();
                assertThat(service.library("DISC_VOLUME_NAMED_SEAT", null, null, null, null, null, null, DAY, PAGE)
                        .getContent()).singleElement().satisfies(row -> {
                    assertThat(row.isSummaryReviewed()).isFalse();
                    assertThat(row.getStage()).isEqualTo("UNREVIEWED");
                    assertThat(row.getTierEffects()).isEmpty();
                });
            } finally {
                txn.rollback();
            }
        }
    }

    @Test
    void emptyDraftIsListedWithZeroCounts() {
        try (var session = sessions.openSession()) {
            var txn = session.beginTransaction();
            try {
                var factory = new JpaRepositoryFactory(session);
                var rules = factory.getRepository(RuleRepository.class);
                var sets = factory.getRepository(RuleSetRepository.class);
                var draft = RuleSet.builder().name("Empty draft").uuid("draft-library-test")
                        .createdAt(java.time.Instant.now()).build();
                session.persist(draft);
                session.flush();
                var service = new RuleSetService(sets, Mappers.getMapper(RuleSetMapper.class), rules);
                var dto = service.getById(draft.getId());
                assertThat(dto.getRulesInSet()).isZero();
                assertThat(dto.getActiveRulesInSet()).isZero();
                assertThat(dto.getReadyRulesInSet()).isZero();
            } finally {
                txn.rollback();
            }
        }
    }
}
