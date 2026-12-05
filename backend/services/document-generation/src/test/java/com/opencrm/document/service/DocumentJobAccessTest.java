package com.opencrm.document.service;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.document.domain.DocumentGenerationJob;
import com.opencrm.document.domain.DocumentType;
import com.opencrm.document.domain.JobStatus;
import com.opencrm.document.dto.DocumentGenerationJobDto;
import com.opencrm.document.mapper.DocumentGenerationJobMapper;
import com.opencrm.document.mapper.DocumentGenerationJobMapperImpl;
import com.opencrm.document.repository.DocumentGenerationJobRepository;
import com.opencrm.security.test.TestCallers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * DRG-951: the job routes are scoped to the caller's tenant. The repository double answers the tenant-scoped
 * finders only for the row's own tenant, so a lookup that ignores the tenant fails these tests.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("DRG-951 document job access: tenant isolation")
class DocumentJobAccessTest {

    private static final long ID = 7L;
    private static final String QUOTE = "Q-001";

    @Mock
    private DocumentGenerationJobRepository jobRepository;
    @Spy
    private DocumentGenerationJobMapper jobMapper = new DocumentGenerationJobMapperImpl();
    @Spy
    private ClauseTenant tenant = new ClauseTenant();
    @InjectMocks
    private DocumentGenerationService service;

    @AfterEach
    void signOut() {
        TestCallers.clear();
    }

    private DocumentGenerationJob storedJob(String tenantId) {
        DocumentGenerationJob job = DocumentGenerationJob.builder()
                .tenantId(tenantId)
                .quoteId(QUOTE)
                .customerId("C-001")
                .documentType(DocumentType.QUOTE_PDF)
                .status(JobStatus.FAILED)
                .idempotencyKey("quote-Q-001-pdf")
                .build();
        job.setId(ID);
        when(jobRepository.findById(ID)).thenReturn(Optional.of(job));
        when(jobRepository.findByIdAndTenantId(any(), any())).thenReturn(Optional.empty());
        when(jobRepository.findByQuoteIdAndTenantId(any(), any())).thenReturn(List.of());
        when(jobRepository.findByStatusAndTenantId(any(), any())).thenReturn(List.of());
        if (tenantId != null) {
            when(jobRepository.findByIdAndTenantId(ID, tenantId)).thenReturn(Optional.of(job));
            when(jobRepository.findByQuoteIdAndTenantId(QUOTE, tenantId)).thenReturn(List.of(job));
            when(jobRepository.findByStatusAndTenantId(JobStatus.FAILED, tenantId)).thenReturn(List.of(job));
        }
        when(jobRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        return job;
    }

    /** A job route, as the controller calls the service. */
    record Route(String name, Function<DocumentGenerationService, Object> call) {
        @Override
        public String toString() {
            return name;
        }
    }

    static Stream<Route> idRoutes() {
        return Stream.of(
                new Route("GET /jobs/{id}", s -> s.getJobById(ID)),
                new Route("POST /jobs/{id}/retry", s -> s.retryJob(ID)));
    }

    static Stream<Route> listRoutes() {
        return Stream.of(
                new Route("GET /jobs/quote/{quoteId}", s -> s.getJobsByQuote(QUOTE)),
                new Route("GET /jobs/status/{status}", s -> s.getJobsByStatus(JobStatus.FAILED)));
    }

    static Stream<Route> allRoutes() {
        return Stream.concat(idRoutes(), listRoutes());
    }

    static Stream<Arguments> idRoutesAndForeignRows() {
        return idRoutes().flatMap(r -> Stream.of(Arguments.of(r, "tenant-a"), Arguments.of(r, null)));
    }

    static Stream<Arguments> listRoutesAndForeignRows() {
        return listRoutes().flatMap(r -> Stream.of(Arguments.of(r, "tenant-a"), Arguments.of(r, null)));
    }

    @ParameterizedTest(name = "{0}, row tenant {1}")
    @MethodSource("idRoutesAndForeignRows")
    void foreignOrLegacyJobIsNotFound(Route route, String rowTenant) {
        DocumentGenerationJob job = storedJob(rowTenant);
        TestCallers.signInUserInTenant("bob", "tenant-b", null, "CPQ.User");

        assertThatThrownBy(() -> route.call().apply(service)).isInstanceOf(ResourceNotFoundException.class);

        assertThat(job.getStatus()).isEqualTo(JobStatus.FAILED);
        verify(jobRepository, never()).save(any());
    }

    @ParameterizedTest(name = "{0}, row tenant {1}")
    @MethodSource("listRoutesAndForeignRows")
    void listsExcludeForeignAndLegacyJobs(Route route, String rowTenant) {
        storedJob(rowTenant);
        TestCallers.signInUserInTenant("bob", "tenant-b", null, "CPQ.User");

        assertThat((List<?>) route.call().apply(service)).isEmpty();
    }

    @ParameterizedTest
    @MethodSource("allRoutes")
    void userWithoutTenantIsForbidden(Route route) {
        storedJob("tenant-a");
        TestCallers.signInUser("carol", "CPQ.User");

        assertForbiddenBeforeLookup(route);
    }

    @ParameterizedTest
    @MethodSource("allRoutes")
    void serviceCallerIsForbidden(Route route) {
        storedJob("tenant-a");
        TestCallers.signInServiceInTenant("some-service", "tenant-a");

        assertForbiddenBeforeLookup(route);
    }

    @ParameterizedTest
    @MethodSource("allRoutes")
    void anonymousCallerIsForbidden(Route route) {
        storedJob("tenant-a");

        assertForbiddenBeforeLookup(route);
    }

    private void assertForbiddenBeforeLookup(Route route) {
        assertThatThrownBy(() -> route.call().apply(service))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
        verifyNoInteractions(jobRepository);
    }

    @ParameterizedTest
    @MethodSource("listRoutes")
    void ownTenantSeesItsJobs(Route route) {
        storedJob("tenant-a");
        TestCallers.signInUserInTenant("alice", "tenant-a", null, "CPQ.User");

        assertThat((List<?>) route.call().apply(service))
                .singleElement()
                .isInstanceOfSatisfying(DocumentGenerationJobDto.class, d -> assertThat(d.getId()).isEqualTo(ID));
    }
}
