package com.opencrm.pricing.guidance;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.customer.CustomerSegment;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("GuidanceBandService")
class GuidanceBandServiceTest {

    private static final LocalDate JAN = LocalDate.of(2026, 1, 1);
    private static final LocalDate JUN_30 = LocalDate.of(2026, 6, 30);

    @Mock private GuidanceBandRepository repository;
    private GuidanceBandService service;

    @BeforeEach
    void setUp() {
        service = new GuidanceBandService(repository, new GuidanceBandMapperImpl());
    }

    private static GuidanceBandRecordRequest.GuidanceBandRecordRequestBuilder request() {
        return GuidanceBandRecordRequest.builder()
                .segment(CustomerSegment.ENTERPRISE)
                .volumeFrom(new BigDecimal("0"))
                .floorPct(new BigDecimal("0.1000"))
                .targetPct(new BigDecimal("0.2000"))
                .ceilingPct(new BigDecimal("0.3000"))
                .effectiveFrom(JAN)
                .bandSetVersion("2026-H1");
    }

    private static GuidanceBand band(long id, String product, String from, String to,
                                     LocalDate effFrom, LocalDate effTo, String version) {
        GuidanceBand b = GuidanceBand.builder()
                .segment(CustomerSegment.ENTERPRISE)
                .productExternalId(product)
                .volumeFrom(new BigDecimal(from))
                .volumeTo(to == null ? null : new BigDecimal(to))
                .floorPct(new BigDecimal("0.10"))
                .targetPct(new BigDecimal("0.20"))
                .ceilingPct(new BigDecimal("0.30"))
                .effectiveFrom(effFrom)
                .effectiveTo(effTo)
                .bandSetVersion(version)
                .build();
        b.setId(id);
        b.setUuid("uuid-" + id);
        return b;
    }

    // ---------- RecordBand: validation ----------

    @Test
    @DisplayName("rejects floor > target")
    void rejectsFloorAboveTarget() {
        var req = request().floorPct(new BigDecimal("0.25")).build();
        assertThatThrownBy(() -> service.recordBand(req))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("floor <= target <= ceiling");
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("rejects target > ceiling")
    void rejectsTargetAboveCeiling() {
        var req = request().targetPct(new BigDecimal("0.35")).build();
        assertThatThrownBy(() -> service.recordBand(req))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("floor <= target <= ceiling");
    }

    @Test
    @DisplayName("accepts floor == target == ceiling")
    void acceptsEqualPercentages() {
        when(repository.findLiveByScope(any(), any())).thenReturn(List.of());
        when(repository.saveAndFlush(any())).thenAnswer(i -> i.getArgument(0));
        var req = request().floorPct(new BigDecimal("0.2")).targetPct(new BigDecimal("0.2"))
                .ceilingPct(new BigDecimal("0.2")).build();
        assertThat(service.recordBand(req).getTargetPct()).isEqualByComparingTo("0.2");
    }

    @Test
    @DisplayName("rejects percentages outside 0..1")
    void rejectsPercentagesOutOfRange() {
        assertThatThrownBy(() -> service.recordBand(request().floorPct(new BigDecimal("-0.01")).build()))
                .isInstanceOf(BusinessException.class).hasMessageContaining("between 0 and 1");
        assertThatThrownBy(() -> service.recordBand(request().ceilingPct(new BigDecimal("1.01")).build()))
                .isInstanceOf(BusinessException.class).hasMessageContaining("between 0 and 1");
    }

    @Test
    @DisplayName("rejects missing segment, percentages, version label and effectiveFrom")
    void rejectsMissingRequired() {
        assertThatThrownBy(() -> service.recordBand(request().segment(null).build()))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.recordBand(request().targetPct(null).build()))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.recordBand(request().bandSetVersion(" ").build()))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.recordBand(request().effectiveFrom(null).build()))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("rejects empty volume range (volumeTo <= volumeFrom) and negative volumeFrom")
    void rejectsBadVolumeRange() {
        assertThatThrownBy(() -> service.recordBand(
                request().volumeFrom(new BigDecimal("10")).volumeTo(new BigDecimal("10")).build()))
                .isInstanceOf(BusinessException.class).hasMessageContaining("volumeTo");
        assertThatThrownBy(() -> service.recordBand(request().volumeFrom(new BigDecimal("-1")).build()))
                .isInstanceOf(BusinessException.class).hasMessageContaining("volumeFrom");
    }

    @Test
    @DisplayName("rejects effectiveTo before effectiveFrom")
    void rejectsBadEffectiveWindow() {
        assertThatThrownBy(() -> service.recordBand(request().effectiveTo(JAN.minusDays(1)).build()))
                .isInstanceOf(BusinessException.class).hasMessageContaining("effectiveTo");
    }

    // ---------- RecordBand: overlap ----------

    @Test
    @DisplayName("rejects overlapping volume range and effective window in the same segment+product scope")
    void rejectsOverlap() {
        when(repository.findLiveByScope(CustomerSegment.ENTERPRISE, "SKU-1")).thenReturn(List.of(
                band(1, "SKU-1", "0", "100", JAN, JUN_30, "2026-H1")));
        var req = request().productExternalId("SKU-1")
                .volumeFrom(new BigDecimal("50")).volumeTo(new BigDecimal("200"))
                .effectiveFrom(JUN_30).effectiveTo(null).build(); // effective bounds are inclusive: Jun 30 overlaps
        assertThatThrownBy(() -> service.recordBand(req))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getMessage()).contains("overlaps");
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getErrorCode()).isEqualTo("GUIDANCE_BAND_OVERLAP");
                });
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("allows adjacent volume ranges (volumeTo exclusive == next volumeFrom)")
    void allowsAdjacentVolume() {
        when(repository.findLiveByScope(any(), eq("SKU-1"))).thenReturn(List.of(
                band(1, "SKU-1", "0", "100", JAN, null, "2026-H1")));
        when(repository.saveAndFlush(any())).thenAnswer(i -> i.getArgument(0));
        var req = request().productExternalId("SKU-1").volumeFrom(new BigDecimal("100")).build();
        assertThat(service.recordBand(req).getVolumeFrom()).isEqualByComparingTo("100");
    }

    @Test
    @DisplayName("allows adjacent effective windows (day after previous effectiveTo)")
    void allowsAdjacentEffective() {
        when(repository.findLiveByScope(any(), any())).thenReturn(List.of(
                band(1, null, "0", null, JAN, JUN_30, "2026-H1")));
        when(repository.saveAndFlush(any())).thenAnswer(i -> i.getArgument(0));
        var req = request().effectiveFrom(JUN_30.plusDays(1)).bandSetVersion("2026-H2").build();
        assertThat(service.recordBand(req).getBandSetVersion()).isEqualTo("2026-H2");
    }

    @Test
    @DisplayName("overlap check looks only at the same segment+product scope")
    void overlapCheckUsesScope() {
        when(repository.findLiveByScope(CustomerSegment.ENTERPRISE, "")).thenReturn(List.of());
        when(repository.saveAndFlush(any())).thenAnswer(i -> i.getArgument(0));
        service.recordBand(request().build());
        verify(repository).findLiveByScope(CustomerSegment.ENTERPRISE, "");
    }

    @Test
    @DisplayName("a DB exclusion-constraint race is surfaced as GUIDANCE_BAND_OVERLAP")
    void constraintRaceTranslated() {
        when(repository.findLiveByScope(any(), any())).thenReturn(List.of());
        when(repository.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException(
                "ERROR: conflicting key value violates exclusion constraint \"guidance_bands_no_overlap\""));
        assertThatThrownBy(() -> service.recordBand(request().build()))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getErrorCode()).isEqualTo("GUIDANCE_BAND_OVERLAP");
                });
    }

    @Test
    @DisplayName("blank productExternalId is normalised to segment-wide (null)")
    void blankProductIsSegmentWide() {
        when(repository.findLiveByScope(CustomerSegment.ENTERPRISE, "")).thenReturn(List.of());
        when(repository.saveAndFlush(any())).thenAnswer(i -> i.getArgument(0));
        assertThat(service.recordBand(request().productExternalId("  ").build()).getProductExternalId()).isNull();
    }

    // ---------- GetGuidanceBand ----------

    private void candidates(GuidanceBand... bands) {
        when(repository.findCandidates(any(), any(), any(), any())).thenReturn(List.of(bands));
    }

    @Test
    @DisplayName("returns floor/target/ceiling, bandSetVersion and source id")
    void returnsBandWithVersionAndSource() {
        candidates(band(7, null, "0", null, JAN, null, "2026-H1"));
        var result = service.getGuidanceBand(CustomerSegment.ENTERPRISE, "SKU-1", BigDecimal.TEN, JAN);
        assertThat(result.found()).isTrue();
        assertThat(result.band().getFloorPct()).isEqualByComparingTo("0.10");
        assertThat(result.band().getTargetPct()).isEqualByComparingTo("0.20");
        assertThat(result.band().getCeilingPct()).isEqualByComparingTo("0.30");
        assertThat(result.band().getBandSetVersion()).isEqualTo("2026-H1");
        assertThat(result.band().getId()).isEqualTo(7L);
        assertThat(result.matchedScope()).isEqualTo(GuidanceBandScope.SEGMENT);
    }

    @Test
    @DisplayName("product-specific band beats segment-wide band even when the segment-wide range is narrower")
    void productSpecificBeatsSegmentWide() {
        candidates(
                band(1, null, "10", "20", JAN, null, "v1"),
                band(2, "SKU-1", "0", null, JAN, null, "v1"));
        var result = service.getGuidanceBand(CustomerSegment.ENTERPRISE, "SKU-1", new BigDecimal("15"), JAN);
        assertThat(result.band().getId()).isEqualTo(2L);
        assertThat(result.matchedScope()).isEqualTo(GuidanceBandScope.PRODUCT);
    }

    @Test
    @DisplayName("falls back to the segment-wide band when no product-specific band matches")
    void fallsBackToSegmentWide() {
        candidates(band(1, null, "0", null, JAN, null, "v1"));
        var result = service.getGuidanceBand(CustomerSegment.ENTERPRISE, "SKU-9", BigDecimal.ONE, JAN);
        assertThat(result.band().getId()).isEqualTo(1L);
        assertThat(result.matchedScope()).isEqualTo(GuidanceBandScope.SEGMENT);
    }

    @Test
    @DisplayName("within a scope the most specific (narrowest) volume range wins if the DB ever returns several")
    void narrowestVolumeRangeWinsWithinScope() {
        candidates(
                band(1, null, "0", null, JAN, null, "v1"),
                band(2, null, "0", "1000", JAN, null, "v1"),
                band(3, null, "0", "100", JAN, null, "v1"));
        var result = service.getGuidanceBand(CustomerSegment.ENTERPRISE, null, new BigDecimal("5"), JAN);
        assertThat(result.band().getId()).isEqualTo(3L);
    }

    @Test
    @DisplayName("no candidates yields a not-found result with a reason naming the inputs")
    void notFoundHasReason() {
        candidates();
        var result = service.getGuidanceBand(CustomerSegment.SMB, "SKU-1", new BigDecimal("5"), JAN);
        assertThat(result.found()).isFalse();
        assertThat(result.band()).isNull();
        assertThat(result.reason()).contains("SMB").contains("SKU-1").contains("5").contains("2026-01-01");
    }

    @Test
    @DisplayName("asOf defaults to today when omitted")
    void asOfDefaultsToToday() {
        candidates();
        service.getGuidanceBand(CustomerSegment.SMB, null, BigDecimal.ONE, null);
        verify(repository).findCandidates(eq(CustomerSegment.SMB), eq(""), eq(BigDecimal.ONE), eq(LocalDate.now()));
    }

    @Test
    @DisplayName("negative or missing volume / missing segment are rejected")
    void rejectsBadLookupInputs() {
        assertThatThrownBy(() -> service.getGuidanceBand(null, null, BigDecimal.ONE, JAN))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.getGuidanceBand(CustomerSegment.SMB, null, null, JAN))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.getGuidanceBand(CustomerSegment.SMB, null, new BigDecimal("-1"), JAN))
                .isInstanceOf(BusinessException.class);
    }
}
