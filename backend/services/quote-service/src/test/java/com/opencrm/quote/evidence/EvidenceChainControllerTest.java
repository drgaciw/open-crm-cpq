package com.opencrm.quote.evidence;

import com.opencrm.common.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DisplayName("Evidence chain export (DRG-312 AC3)")
class EvidenceChainControllerTest {

    private EvidenceChainService service;
    private EvidenceChainController controller;
    private EvidenceChainDto chain;

    @BeforeEach
    void setUp() {
        service = mock(EvidenceChainService.class);
        controller = new EvidenceChainController(service);
        chain = new EvidenceChainDto(42L, "Q-EVID-1", Instant.parse("2026-11-01T10:00:00Z"), false, List.of(
                new EvidenceLink(1, EvidenceStage.CALCULATION, EvidenceStatus.MISSING, null, null,
                        "no pricing calculation recorded", Map.of())));
        when(service.getEvidenceChain(42L)).thenReturn(chain);
    }

    @Test
    @DisplayName("GET returns the chain in the standard envelope")
    void getReturnsChain() {
        assertThat(controller.get(42L).getData()).isEqualTo(chain);
    }

    @Test
    @DisplayName("format=json downloads the chain as a JSON attachment with ISO timestamps")
    void exportsJson() {
        ResponseEntity<byte[]> response = controller.export(42L, "json");

        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_JSON);
        assertThat(response.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION))
                .contains("attachment").contains("evidence-chain-Q-EVID-1.json");
        String json = new String(response.getBody(), StandardCharsets.UTF_8);
        assertThat(json).contains("\"quoteNumber\" : \"Q-EVID-1\"", "\"status\" : \"MISSING\"",
                "\"generatedAt\" : \"2026-11-01T10:00:00Z\"", "\"complete\" : false");
    }

    @Test
    @DisplayName("format=pdf downloads the rendered PDF")
    void exportsPdf() {
        byte[] pdf = {'%', 'P', 'D', 'F'};
        when(service.exportPdf(chain)).thenReturn(pdf);

        ResponseEntity<byte[]> response = controller.export(42L, "PDF");

        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PDF);
        assertThat(response.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION))
                .contains("evidence-chain-Q-EVID-1.pdf");
        assertThat(response.getBody()).isEqualTo(pdf);
    }

    @Test
    @DisplayName("an unknown format is a 400, not a silent JSON fallback")
    void rejectsUnknownFormat() {
        assertThatThrownBy(() -> controller.export(42L, "xml")).isInstanceOf(BusinessException.class);
    }
}
