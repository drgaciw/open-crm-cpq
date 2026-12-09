package com.opencrm.contract.fulfilment;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.contract.fulfilment.FulfillmentDecompositionDtos.DecomposeFulfillmentRequest;
import com.opencrm.contract.fulfilment.FulfillmentDecompositionDtos.DecomposeFulfillmentResponse;
import com.opencrm.contract.fulfilment.FulfillmentDecompositionDtos.FulfillmentRequestView;
import com.opencrm.contract.security.CallerTenant;
import com.opencrm.security.CurrentActor;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** DRG-578 REST API for action-aware fulfilment decomposition and durable evidence lookup. */
@RestController
@RequestMapping(FulfillmentDecompositionController.PATH)
@RequiredArgsConstructor
public class FulfillmentDecompositionController {

    public static final String PATH = "/api/v1/contracts/fulfilment-decomposition";

    private final FulfillmentDecompositionService service;
    private final CurrentActor currentActor;

    @PostMapping("/decompose")
    public ApiResponse<DecomposeFulfillmentResponse> decompose(@RequestBody DecomposeFulfillmentRequest request) {
        UUID tenantId = CallerTenant.required();
        return ApiResponse.success(service.decomposeAndPersist(tenantId, currentActor.id(), request));
    }

    @GetMapping("/documents/{documentId}")
    public ApiResponse<List<FulfillmentRequestView>> listByDocument(@PathVariable UUID documentId) {
        UUID tenantId = CallerTenant.required();
        return ApiResponse.success(service.listByDocument(tenantId, documentId));
    }
}
