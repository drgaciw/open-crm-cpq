package com.opencrm.pricing.guidance;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.customer.CustomerSegment;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;

/**
 * DRG-438 guidance bands: RecordBand and GetGuidanceBand.
 *
 * <p><b>Resolution precedence</b> (for a segment, product, volume and asOf date):
 * <ol>
 *   <li>Only bands whose volume range {@code [volumeFrom, volumeTo)} contains the volume and whose
 *       effective window {@code [effectiveFrom, effectiveTo]} contains asOf are considered.</li>
 *   <li>A product-specific band beats a segment-wide band, regardless of which range is narrower.</li>
 *   <li>Within a scope the narrowest volume range wins. The V14 exclusion constraint makes more than
 *       one match within a scope impossible, so this (and the final effectiveFrom/id tiebreak) is purely
 *       defensive determinism.</li>
 * </ol>
 * Versioning is by effective-dated windows; a new band set is recorded by closing the old windows
 * and recording new rows with a new {@code bandSetVersion} label.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class GuidanceBandService {

    static final String OVERLAP_CODE = "GUIDANCE_BAND_OVERLAP";

    private final GuidanceBandRepository repository;
    private final GuidanceBandMapper mapper;

    /** Validates and records a band; rejects overlap with an existing band in the same scope. */
    public GuidanceBandDto recordBand(GuidanceBandRecordRequest request) {
        GuidanceBand band = validate(request);
        String productKey = productKey(band.getProductExternalId());

        for (GuidanceBand existing : repository.findLiveByScope(band.getSegment(), productKey)) {
            if (overlaps(existing, band)) {
                throw overlap(band, existing.getId());
            }
        }
        try {
            GuidanceBand saved = repository.saveAndFlush(band);
            log.info("Recorded guidance band {} ({} / {}, version {})", saved.getId(), saved.getSegment(),
                    saved.getProductExternalId(), saved.getBandSetVersion());
            return mapper.toDto(saved);
        } catch (DataIntegrityViolationException ex) {
            // A concurrent writer slipped past the application check; the V14 exclusion constraint caught it.
            throw overlap(band, null);
        }
    }

    /** Finds the applicable band, or a not-found result with a reason. {@code asOf} defaults to today. */
    @Transactional(readOnly = true)
    public GuidanceBandResolution getGuidanceBand(CustomerSegment segment, String productExternalId,
                                                  BigDecimal volume, LocalDate asOf) {
        if (segment == null) {
            throw new BusinessException("segment is required", "INVALID_GUIDANCE_BAND_QUERY");
        }
        if (volume == null || volume.signum() < 0) {
            throw new BusinessException("volume is required and must be >= 0", "INVALID_GUIDANCE_BAND_QUERY");
        }
        LocalDate date = asOf != null ? asOf : LocalDate.now();
        String product = normalizeProduct(productExternalId);

        List<GuidanceBand> candidates = repository.findCandidates(segment, productKey(product), volume, date);
        var best = candidates.stream()
                .min(Comparator
                        .comparing((GuidanceBand b) -> b.getProductExternalId() == null) // product-specific first
                        .thenComparing(GuidanceBandService::volumeSpan,
                                Comparator.nullsLast(Comparator.<BigDecimal>naturalOrder())) // narrowest first
                        .thenComparing(guidanceBand -> guidanceBand.getEffectiveFrom(), Comparator.reverseOrder())
                        .thenComparing(guidanceBand -> guidanceBand.getId(), Comparator.nullsLast(Comparator.<Long>reverseOrder())));
        if (best.isEmpty()) {
            return GuidanceBandResolution.notFound(String.format(
                    "No guidance band for segment %s, product %s, volume %s as of %s",
                    segment, product == null ? "(any)" : product, volume.toPlainString(), date));
        }
        GuidanceBand band = best.get();
        GuidanceBandScope scope = band.getProductExternalId() == null
                ? GuidanceBandScope.SEGMENT : GuidanceBandScope.PRODUCT;
        return GuidanceBandResolution.found(mapper.toDto(band), scope);
    }

    // ---- helpers ----

    private static GuidanceBand validate(GuidanceBandRecordRequest r) {
        if (r == null) throw invalid("request is required");
        if (r.getSegment() == null) throw invalid("segment is required");
        if (r.getFloorPct() == null || r.getTargetPct() == null || r.getCeilingPct() == null) {
            throw invalid("floorPct, targetPct and ceilingPct are required");
        }
        if (r.getEffectiveFrom() == null) throw invalid("effectiveFrom is required");
        if (r.getBandSetVersion() == null || r.getBandSetVersion().isBlank()) {
            throw invalid("bandSetVersion is required");
        }
        for (BigDecimal pct : List.of(r.getFloorPct(), r.getTargetPct(), r.getCeilingPct())) {
            if (pct.signum() < 0 || pct.compareTo(BigDecimal.ONE) > 0) {
                throw invalid("floorPct, targetPct and ceilingPct must be between 0 and 1");
            }
        }
        if (r.getFloorPct().compareTo(r.getTargetPct()) > 0 || r.getTargetPct().compareTo(r.getCeilingPct()) > 0) {
            throw invalid("Band must satisfy floor <= target <= ceiling");
        }
        BigDecimal volumeFrom = r.getVolumeFrom() != null ? r.getVolumeFrom() : BigDecimal.ZERO;
        if (volumeFrom.signum() < 0) throw invalid("volumeFrom must be >= 0");
        if (r.getVolumeTo() != null && r.getVolumeTo().compareTo(volumeFrom) <= 0) {
            throw invalid("volumeTo must be greater than volumeFrom (volumeTo is exclusive)");
        }
        if (r.getEffectiveTo() != null && r.getEffectiveTo().isBefore(r.getEffectiveFrom())) {
            throw invalid("effectiveTo must not be before effectiveFrom");
        }
        return GuidanceBand.builder()
                .segment(r.getSegment())
                .productExternalId(normalizeProduct(r.getProductExternalId()))
                .volumeFrom(volumeFrom)
                .volumeTo(r.getVolumeTo())
                .floorPct(r.getFloorPct())
                .targetPct(r.getTargetPct())
                .ceilingPct(r.getCeilingPct())
                .effectiveFrom(r.getEffectiveFrom())
                .effectiveTo(r.getEffectiveTo())
                .bandSetVersion(r.getBandSetVersion().trim())
                .build();
    }

    /** Volume ranges are half-open [from, to); effective windows are inclusive. Null upper = unbounded. */
    private static boolean overlaps(GuidanceBand a, GuidanceBand b) {
        boolean volume = (a.getVolumeTo() == null || b.getVolumeFrom().compareTo(a.getVolumeTo()) < 0)
                && (b.getVolumeTo() == null || a.getVolumeFrom().compareTo(b.getVolumeTo()) < 0);
        boolean window = (a.getEffectiveTo() == null || !b.getEffectiveFrom().isAfter(a.getEffectiveTo()))
                && (b.getEffectiveTo() == null || !a.getEffectiveFrom().isAfter(b.getEffectiveTo()));
        return volume && window;
    }

    /** Open-ended ranges have no span (null) and sort last. */
    private static BigDecimal volumeSpan(GuidanceBand b) {
        return b.getVolumeTo() == null ? null : b.getVolumeTo().subtract(b.getVolumeFrom());
    }

    private static String normalizeProduct(String product) {
        return product == null || product.isBlank() ? null : product.trim();
    }

    /** Empty string stands for "segment-wide", matching COALESCE(product_external_id, '') in V14. */
    private static String productKey(String product) {
        return product == null ? "" : product;
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(message, "INVALID_GUIDANCE_BAND");
    }

    private static BusinessException overlap(GuidanceBand band, Long conflictingId) {
        return new BusinessException(String.format(
                "Guidance band overlaps an existing band%s for segment %s, product %s "
                        + "(volume range and effective window must not overlap)",
                conflictingId == null ? "" : " (id " + conflictingId + ")",
                band.getSegment(), band.getProductExternalId() == null ? "(all)" : band.getProductExternalId()),
                HttpStatus.CONFLICT,
                OVERLAP_CODE);
    }
}
