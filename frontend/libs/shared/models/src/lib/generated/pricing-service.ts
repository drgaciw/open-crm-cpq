// Generated from pricing-service.openapi.json by npm run contracts:generate.
export interface paths {
    "/api/v1/cost-basis/imports": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["CostBasisImportController_list"];
        put?: never;
        post: operations["CostBasisImportController_ingest"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/cost-basis/products/{productExternalId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["CostBasisLookupController_find"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/pricing-customers": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["CustomerController_list"];
        put?: never;
        post: operations["CustomerController_create"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/pricing-customers/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["CustomerController_getById"];
        put: operations["CustomerController_update"];
        post?: never;
        delete: operations["CustomerController_delete"];
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/pricing/amendments/evaluate": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["AmendmentPricePolicyController_evaluate"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/pricing/arr-bridge/evaluate": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ArrBridgeController_evaluate"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/pricing/audit/{quoteExternalId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["PricingExecutionController_getAuditTrail"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/pricing/commitments/preview": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["CommitmentController_preview"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/pricing/continuation/evaluate": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ContinuationEvaluateController_evaluate"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/pricing/contracted-prices": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ContractedPriceController_record"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/pricing/contracted-prices/resolve": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ContractedPriceController_resolve"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/pricing/conversions/evaluate": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ConversionPricingController_evaluate"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/pricing/currency-rates": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["CurrencyRateController_get"];
        put?: never;
        post: operations["CurrencyRateController_record"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/pricing/decisions/confirm": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["CommercialDecisionController_confirm"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/pricing/decisions/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["CommercialDecisionController_getById"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/pricing/decisions/{id}/verify-digest": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["CommercialDecisionController_verifyDigest"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/pricing/execute": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["PricingExecutionController_execute"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/pricing/guidance-bands": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["GuidanceBandController_record"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/pricing/guidance-bands/resolve": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["GuidanceBandController_resolve"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/pricing/maintenance/evaluate": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["MaintenancePricingController_evaluate"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/pricing/optimize": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["PriceOptimizationController_optimize"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/pricing/price-lines": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["PriceLinesController_priceLines"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/pricing/procedures": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["PricingProcedureController_define"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/pricing/procedures/{procedureKey}/released": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["PricingProcedureController_getReleased"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/pricing/procedures/{procedureKey}/versions/{versionNumber}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["PricingProcedureController_get"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/pricing/procedures/{procedureKey}/versions/{versionNumber}/release": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["PricingProcedureController_release"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/pricing/rate-tiers": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["RateTierController_create"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/pricing/rate-tiers/evaluate": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["RateTierController_evaluate"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/pricing/rate-tiers/resolve": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["RateTierController_resolve"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/pricing/rate-tiers/{uuid}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["RateTierController_getByUuid"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/pricing/rebates/accruals": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["RebateController_accrueRebate"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/pricing/rebates/partners/{partnerId}/balance": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["RebateController_getPartnerBalance"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/pricing/rebates/programs": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["RebateController_listPrograms"];
        put?: never;
        post: operations["RebateController_defineProgram"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/pricing/rebates/programs/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["RebateController_getProgram"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/pricing/release-checks": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ReleaseCheckController_run"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/pricing/release-checks/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ReleaseCheckController_read"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/pricing/release-checks/{id}/draft": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ReleaseCheckController_draft"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/pricing/release-checks/{id}/replay": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ReleaseCheckController_replay"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/pricing/release-checks/{id}/review": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ReleaseCheckController_review"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/pricing/simulate": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["PricingExecutionController_simulate"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/pricing/simulate/bulk": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["PricingExecutionController_simulateBulk"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/pricing/ssp/resolve": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["SspController_resolve"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/pricing/traces/{auditId}/replay": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["CalculationTraceController_replay"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/pricing/waterfall/{quoteExternalId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["PricingExecutionController_explainWaterfall"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/pricing/waterfall/{quoteExternalId}/lines/{lineIndex}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["PricingExecutionController_explainWaterfallLine"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/rule-sets": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["RuleSetController_list"];
        put?: never;
        post: operations["RuleSetController_create"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/rule-sets/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["RuleSetController_getById"];
        put: operations["RuleSetController_update"];
        post?: never;
        delete: operations["RuleSetController_delete"];
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/rule-sets/{id}/activate": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["RuleSetController_activate"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/rule-sets/{id}/deprecate": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["RuleSetController_deprecate"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/rules": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["RuleController_create"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/rules/by-rule-set/{ruleSetId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["RuleController_listByRuleSet"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/rules/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["RuleController_getById"];
        put: operations["RuleController_update"];
        post?: never;
        delete: operations["RuleController_delete"];
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/rules/{id}/impact": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["RuleController_impact"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/rules/{id}/validate": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["RuleController_validate"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
}
export type webhooks = Record<string, never>;
export interface components {
    schemas: {
        AmendmentPricePolicyDtosAmendmentPricePolicyRequest: {
            approvalRef?: string | null;
            /** Format: int32 */
            billingPeriodDays?: number | null;
            /** Format: date */
            billingPeriodEndDate?: string | null;
            /** Format: date */
            billingPeriodStartDate?: string | null;
            /** @enum {string|null} */
            chargeType?: "RECURRING" | "ONE_TIME" | null;
            contractedUnitPrice?: number | null;
            /** @enum {string|null} */
            creditPolicy?: "NO_CREDIT" | "PRORATED_CREDIT" | null;
            currencyCode: string;
            /** Format: date */
            effectiveDate?: string | null;
            explicitTerminationFee?: number | null;
            /** Format: int32 */
            fullFollowingPeriods?: number | null;
            legalOverridePermitted?: boolean | null;
            overrideActor?: string | null;
            overrideReasonCode?: string | null;
            overrideValue?: number | null;
            postAmendmentQuantity?: number | null;
            /** Format: int64 */
            priceBookId?: number | null;
            /** @enum {string|null} */
            priceMode?: "RETAIN_CONTRACTED" | "LIST" | "OVERRIDE" | null;
            pricingDigest?: string | null;
            productExternalId?: string | null;
            quantity: number;
            quoteId?: string | null;
            region?: string | null;
            /** Format: int32 */
            remainingDays?: number | null;
            /** Format: int32 */
            revision?: number | null;
            /** @enum {string|null} */
            terminationFeePolicy?: "NO_FEE" | "EXPLICIT_FEE" | null;
            unitOfMeasure?: string | null;
        };
        AmendmentPricePolicyDtosAmendmentPricePolicyResponse: {
            amountDueNow?: number | null;
            /** Format: int32 */
            billingPeriodDays?: number | null;
            /** @enum {string|null} */
            chargeType?: "RECURRING" | "ONE_TIME" | null;
            creditAmount?: number | null;
            /** @enum {string|null} */
            creditPolicy?: "NO_CREDIT" | "PRORATED_CREDIT" | null;
            currencyCode?: string | null;
            effectiveUnitPrice?: number | null;
            followingPeriodsAmount?: number | null;
            grossAmount?: number | null;
            netAmount?: number | null;
            openingStubAmount?: number | null;
            /** Format: int32 */
            openingStubDays?: number | null;
            overrideEvidence?: components["schemas"]["AmendmentPricePolicyDtosOverrideEvidence"] | null;
            /** @enum {string|null} */
            priceMode?: "RETAIN_CONTRACTED" | "LIST" | "OVERRIDE" | null;
            prorationFactor?: number | null;
            quantity?: number | null;
            recurringRunRate?: number | null;
            /** Format: int32 */
            remainingDays?: number | null;
            resolvedListUnitPrice?: number | null;
            resolvedPriceBookVersionId?: string | null;
            terminationFeeAmount?: number | null;
            /** @enum {string|null} */
            terminationFeePolicy?: "NO_FEE" | "EXPLICIT_FEE" | null;
            traceDigest?: string | null;
            unusedServiceCredit?: number | null;
        };
        AmendmentPricePolicyDtosOverrideEvidence: {
            approvalRef?: string | null;
            overrideActor?: string | null;
            overrideReasonCode?: string | null;
            overrideValue?: number | null;
        };
        ApiResponseAmendmentPricePolicyDtosAmendmentPricePolicyResponse: {
            data?: components["schemas"]["AmendmentPricePolicyDtosAmendmentPricePolicyResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseArrBridgeDtosArrBridgeEvaluationResponse: {
            data?: components["schemas"]["ArrBridgeDtosArrBridgeEvaluationResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseBulkPricingSimulationResponse: {
            data?: components["schemas"]["BulkPricingSimulationResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseCalculationReplayResult: {
            data?: components["schemas"]["CalculationReplayResult"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseCommercialDecisionDtosCommercialDecisionSnapshotDto: {
            data?: components["schemas"]["CommercialDecisionDtosCommercialDecisionSnapshotDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseCommercialDecisionDtosDigestVerificationDto: {
            data?: components["schemas"]["CommercialDecisionDtosDigestVerificationDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseCommitmentPreviewPreview: {
            data?: components["schemas"]["CommitmentPreviewPreview"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseContinuationEvaluateResponse: {
            data?: components["schemas"]["ContinuationEvaluateResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseContractedPriceDto: {
            data?: components["schemas"]["ContractedPriceDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseConversionPricingDtosConversionPricingResponse: {
            data?: components["schemas"]["ConversionPricingDtosConversionPricingResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseCostBasisImportReport: {
            data?: components["schemas"]["CostBasisImportReport"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseCostBasisView: {
            data?: components["schemas"]["CostBasisView"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseCurrencyRateDto: {
            data?: components["schemas"]["CurrencyRateDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseCustomerDto: {
            data?: components["schemas"]["CustomerDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseGuidanceBandDto: {
            data?: components["schemas"]["GuidanceBandDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseGuidanceBandResolution: {
            data?: components["schemas"]["GuidanceBandResolution"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListPricingAuditEntryDto: {
            data?: components["schemas"]["PricingAuditEntryDto"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListRebateDtosRebateProgramDto: {
            data?: components["schemas"]["RebateDtosRebateProgramDto"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseMaintenancePricingDtosMaintenancePricingResponse: {
            data?: components["schemas"]["MaintenancePricingDtosMaintenancePricingResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponsePageCostBasisImportSummary: {
            data?: components["schemas"]["PageCostBasisImportSummary"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponsePageCustomerDto: {
            data?: components["schemas"]["PageCustomerDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponsePageInfo: {
            hasNext?: boolean;
            hasPrevious?: boolean;
            /** Format: int32 */
            page?: number;
            /** Format: int32 */
            size?: number;
            /** Format: int64 */
            totalElements?: number;
            /** Format: int32 */
            totalPages?: number;
        };
        ApiResponsePageRuleDto: {
            data?: components["schemas"]["PageRuleDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponsePageRuleSetDto: {
            data?: components["schemas"]["PageRuleSetDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponsePriceLinesResponse: {
            data?: components["schemas"]["PriceLinesResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponsePriceOptimizationResponse: {
            data?: components["schemas"]["PriceOptimizationResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponsePricingProcedureDto: {
            data?: components["schemas"]["PricingProcedureDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponsePricingResult: {
            data?: components["schemas"]["PricingResult"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponsePricingWaterfall: {
            data?: components["schemas"]["PricingWaterfall"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseRateTierEvaluationResponse: {
            data?: components["schemas"]["RateTierEvaluationResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseRateTierScheduleDto: {
            data?: components["schemas"]["RateTierScheduleDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseRebateDtosPartnerRebateBalanceDto: {
            data?: components["schemas"]["RebateDtosPartnerRebateBalanceDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseRebateDtosRebateAccrualDto: {
            data?: components["schemas"]["RebateDtosRebateAccrualDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseRebateDtosRebateProgramDto: {
            data?: components["schemas"]["RebateDtosRebateProgramDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseReleaseReport: {
            data?: components["schemas"]["ReleaseReport"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseReleaseReportDraft: {
            data?: components["schemas"]["ReleaseReportDraft"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseRuleDto: {
            data?: components["schemas"]["RuleDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseRuleImpactDto: {
            data?: components["schemas"]["RuleImpactDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseRuleSetDto: {
            data?: components["schemas"]["RuleSetDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseSspBasis: {
            data?: components["schemas"]["SspBasis"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseVoid: {
            data?: Record<string, never>;
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ArrBridgeDtosArrBridgeComponents: {
            base?: number | null;
            churn?: number | null;
            conversion?: number | null;
            crossSell?: number | null;
            endingArr?: number | null;
            priceEffect?: number | null;
            qtyEffect?: number | null;
        };
        ArrBridgeDtosArrBridgeEvaluationRequest: {
            currencyCode?: string | null;
            lines: components["schemas"]["ArrBridgeDtosArrBridgeLineInput"][];
            /** @enum {string} */
            operation: "AMENDMENT" | "RENEWAL" | "CONVERSION";
            overrideAppliedAfterCompute?: boolean | null;
            policyVersionIds?: string[] | null;
            replacedQuantityMap?: {
                [key: string]: number;
            } | null;
        };
        ArrBridgeDtosArrBridgeEvaluationResponse: {
            /** Format: date-time */
            computedAt?: string | null;
            crmPushPerformed?: boolean;
            currencyCode?: string | null;
            lineResults?: components["schemas"]["ArrBridgeDtosArrBridgeLineResult"][] | null;
            /** @enum {string|null} */
            operation?: "AMENDMENT" | "RENEWAL" | "CONVERSION" | null;
            policyVersionIds?: string[] | null;
            pricingWarnings?: string[] | null;
            rollup?: components["schemas"]["ArrBridgeDtosArrBridgeComponents"] | null;
            uncomputedReason?: string | null;
        };
        ArrBridgeDtosArrBridgeLineInput: {
            conversionAnchor?: boolean | null;
            currencyCode: string;
            /** @enum {string} */
            lineKind: "RECURRING" | "ONE_TIME" | "CREDIT" | "FEE";
            lineRef: string;
            listDiscountReset?: boolean | null;
            newAnnualizedUnitPrice?: number | null;
            newProduct?: boolean | null;
            newQuantity?: number | null;
            newRecurringArrOverride?: number | null;
            overrideAppliedAfterCompute?: boolean | null;
            priorAnnualizedUnitPrice?: number | null;
            priorQuantity?: number | null;
            priorRecurringArrOverride?: number | null;
            /** @enum {string|null} */
            renewalDisposition?: "RENEW" | "NON_RENEW" | "REPLACE" | null;
        };
        ArrBridgeDtosArrBridgeLineResult: {
            bridge?: components["schemas"]["ArrBridgeDtosArrBridgeComponents"] | null;
            currencyCode?: string | null;
            /** @enum {string|null} */
            lineKind?: "RECURRING" | "ONE_TIME" | "CREDIT" | "FEE" | null;
            lineRef?: string | null;
            pricingWarnings?: string[] | null;
            /** @enum {string|null} */
            renewalDisposition?: "RENEW" | "NON_RENEW" | "REPLACE" | null;
            uncomputedReason?: string | null;
        };
        BulkPricingSimulationRequest: {
            contexts: components["schemas"]["PricingContext"][];
        };
        BulkPricingSimulationResponse: {
            /** Format: int32 */
            failedRequests?: number;
            results?: components["schemas"]["PricingResult"][] | null;
            /** Format: int32 */
            successfulRequests?: number;
            /** Format: int64 */
            totalExecutionTimeMs?: number | null;
            /** Format: int32 */
            totalRequests?: number;
        };
        CalculationReplayResult: {
            /** Format: int64 */
            auditId?: number | null;
            auditUuid?: string | null;
            configHash?: string | null;
            differences?: components["schemas"]["CalculationReplayResultElementDifference"][] | null;
            /** Format: int32 */
            elementsCompared?: number;
            /** @enum {string|null} */
            outcome?: "MATCH" | "MISMATCH" | null;
            priceBookVersion?: string | null;
            procedureVersion?: string | null;
            replayedProcedureVersion?: string | null;
        };
        CalculationReplayResultElementDifference: {
            element?: string | null;
            recorded?: components["schemas"]["JsonNode"] | null;
            replayed?: components["schemas"]["JsonNode"] | null;
        };
        CommercialDecisionDtosCommercialDecisionSnapshotDto: {
            actorId?: string | null;
            /** Format: date-time */
            confirmedAt?: string | null;
            confirmedExtendedAmount?: number | null;
            confirmedUnitPrice?: number | null;
            currencyCode?: string | null;
            explanationsJson?: string | null;
            /** Format: uuid */
            id?: string | null;
            idempotencyKey?: string | null;
            idempotentReplay?: boolean;
            inputsJson?: string | null;
            outputsJson?: string | null;
            policyId?: string | null;
            policyVersion?: string | null;
            pricingMode?: string | null;
            quoteId?: string | null;
            quoteLineId?: string | null;
            /** Format: date-time */
            retentionUntil?: string | null;
            /** Format: int64 */
            scheduleRevision?: number;
            snapshotDigest?: string | null;
            tenantId?: string | null;
        };
        CommercialDecisionDtosConfirmCommercialDecisionRequest: {
            confirmedExtendedAmount: number;
            confirmedUnitPrice: number;
            currencyCode: string;
            explanationsJson: Record<string, never>;
            idempotencyKey: string;
            inputsJson: Record<string, never>;
            outputsJson: Record<string, never>;
            policyId: string;
            policyVersion: string;
            previewOnly?: boolean | null;
            pricingMode: string;
            quoteId: string;
            quoteLineId: string;
            /** Format: int32 */
            retentionDays?: number | null;
            /** Format: int64 */
            scheduleRevision: number;
        };
        CommercialDecisionDtosDigestVerificationDto: {
            digestValid?: boolean;
            /** Format: uuid */
            id?: string | null;
            recomputedDigest?: string | null;
            snapshotDigest?: string | null;
            tenantId?: string | null;
        };
        CommitmentPreviewEstimate: {
            expected?: number | null;
            fee?: string | null;
            high?: number | null;
            low?: number | null;
            scheduleId?: string | null;
            /** Format: int32 */
            scheduleVersion?: number;
        };
        CommitmentPreviewPreview: {
            expected?: components["schemas"]["MinimumSpendResult"] | null;
            high?: components["schemas"]["MinimumSpendResult"] | null;
            input?: components["schemas"]["CommitmentPreviewRequest"] | null;
            low?: components["schemas"]["MinimumSpendResult"] | null;
        };
        CommitmentPreviewRequest: {
            agreement?: components["schemas"]["MinimumSpendAgreement"] | null;
            credits?: components["schemas"]["MinimumSpendCredit"][] | null;
            estimates?: components["schemas"]["CommitmentPreviewEstimate"][] | null;
        };
        ContinuationEvaluateRequest: {
            currency?: string | null;
            lines: components["schemas"]["ContinuationEvaluateRequestLine"][];
            policyAsOf?: string | null;
            policyId?: string | null;
            policyVersion?: string | null;
        };
        ContinuationEvaluateRequestLine: {
            action?: string | null;
            amendMode?: string | null;
            deltaQuantity?: string | null;
            effectiveFrom?: string | null;
            effectiveTo?: string | null;
            endQuantity?: string | null;
            lineRef?: string | null;
            productExternalId?: string | null;
            prorationMethod?: string | null;
            quantitySemantics?: string | null;
            startQuantity?: string | null;
        };
        ContinuationEvaluateResponse: {
            lines?: components["schemas"]["ContinuationEvaluateResponseLine"][];
            policyId?: string;
            policyVersion?: string;
            traceId?: string;
        };
        ContinuationEvaluateResponseLine: {
            endQuantity?: string;
            explanationCodes?: string[];
            inputsDigest?: string;
            lineRef?: string;
            policyDecisionId?: string;
            policyId?: string;
            policyVersion?: string;
            procedureStatus?: string;
            productExternalId?: string;
            traceId?: string;
        };
        ContractedPriceDto: {
            agreementReference?: string | null;
            allowedAdjustments?: string[] | null;
            /** @enum {string|null} */
            applicationMode?: "FINAL" | "BASE" | null;
            currency?: string | null;
            customerExternalId?: string | null;
            id?: string | null;
            productExternalId?: string | null;
            /** Format: date-time */
            recordedAt?: string | null;
            unitPrice?: number | null;
            /** Format: date */
            validFrom?: string | null;
            /** Format: date */
            validTo?: string | null;
        };
        ContractedUnitPrice: {
            allowedAdjustments?: string[] | null;
            /** @enum {string|null} */
            applicationMode?: "FINAL" | "BASE" | null;
            contractedPriceId?: string | null;
            unitPrice?: number | null;
        };
        ConversionPricingDtosConversionPricingRequest: {
            /** @enum {string|null} */
            basis?: "SPEND_PARITY" | "TARGET_LIST_LESS_DISCOUNT" | null;
            capTotalCreditAtGross?: boolean | null;
            creditTransfer?: components["schemas"]["ConversionPricingDtosCreditTransferInput"] | null;
            credits?: components["schemas"]["ConversionPricingDtosCreditEntryInput"][] | null;
            currencyCode: string;
            discountPct?: number | null;
            /** Format: date */
            effectiveDate?: string | null;
            priorAnnualMaintenanceSpend?: number | null;
            quantityMappingRatio?: number | null;
            /** @enum {string|null} */
            quantityRoundingMode?: "HALF_UP" | "CEILING" | "FLOOR" | null;
            /** Format: int32 */
            relationshipVersion?: number | null;
            sourceQuantity?: number | null;
            spendParityMultiple?: number | null;
            targetListUnitPrice?: number | null;
        };
        ConversionPricingDtosConversionPricingResponse: {
            appliedTotalCredit?: number | null;
            /** @enum {string|null} */
            basis?: "SPEND_PARITY" | "TARGET_LIST_LESS_DISCOUNT" | null;
            capTotalCreditAtGross?: boolean;
            creditTransfer?: components["schemas"]["ConversionPricingDtosCreditTransferSnapshot"] | null;
            credits?: components["schemas"]["ConversionPricingDtosEvaluatedCreditItem"][] | null;
            currencyCode?: string | null;
            effectiveAnnualUnitPrice?: number | null;
            /** Format: date */
            effectiveDate?: string | null;
            effectiveMonthlyUnitPrice?: number | null;
            grossAnnualAmount?: number | null;
            netConversionAmount?: number | null;
            quantityMappingRatio?: number | null;
            /** @enum {string|null} */
            quantityRoundingMode?: "HALF_UP" | "CEILING" | "FLOOR" | null;
            /** Format: int32 */
            relationshipVersion?: number | null;
            requestedTotalCredit?: number | null;
            sourceQuantity?: number | null;
            targetQuantity?: number | null;
            traceDigest?: string | null;
            unusedCredit?: number | null;
        };
        ConversionPricingDtosCreditEntryInput: {
            amount?: number | null;
            bookValue?: number | null;
            label?: string | null;
            maxCapAmount?: number | null;
            tradeInPct?: number | null;
            /** @enum {string} */
            type: "UNUSED_PREPAID" | "TRADE_IN_PCT_OF_BOOK" | "FIXED";
        };
        ConversionPricingDtosCreditTransferInput: {
            /** Format: date */
            expiry?: string | null;
            sourceAgreement?: string | null;
            targetAgreement?: string | null;
        };
        ConversionPricingDtosCreditTransferSnapshot: {
            /** Format: date */
            expiry?: string | null;
            sourceAgreement?: string | null;
            targetAgreement?: string | null;
        };
        ConversionPricingDtosEvaluatedCreditItem: {
            effectiveAmount?: number | null;
            label?: string | null;
            maxCapAmount?: number | null;
            rawAmount?: number | null;
            /** @enum {string|null} */
            type?: "UNUSED_PREPAID" | "TRADE_IN_PCT_OF_BOOK" | "FIXED" | null;
        };
        CostBasisImportReport: {
            audit?: components["schemas"]["CostBasisImportSummary"] | null;
            billingUnitCheck?: string | null;
            rejections?: components["schemas"]["RowRejection"][] | null;
        };
        CostBasisImportSummary: {
            /** Format: int32 */
            accepted?: number;
            approvedBy?: string | null;
            contentSha256?: string | null;
            /** Format: int64 */
            exportVersion?: number | null;
            /** Format: int64 */
            importId?: number | null;
            /** Format: date-time */
            ingestedAt?: string | null;
            ingestedBy?: string | null;
            /** Format: int32 */
            inserted?: number;
            /** Format: int32 */
            received?: number;
            /** Format: int32 */
            rejected?: number;
            /** Format: int32 */
            superseded?: number;
            /** Format: int32 */
            unchanged?: number;
            /** Format: int32 */
            unitUnchecked?: number;
        };
        CostBasisView: {
            billingUnit?: string | null;
            components?: components["schemas"]["CostBasisViewComponent"][] | null;
            currency?: string | null;
            /** Format: date */
            effectiveFrom?: string | null;
            /** Format: date */
            effectiveOn?: string | null;
            /** Format: date */
            pricedOn?: string | null;
            productExternalId?: string | null;
            unitCost?: number | null;
            /** Format: int64 */
            version?: number;
        };
        CostBasisViewComponent: {
            /** @enum {string|null} */
            component?: "DIRECT" | "COST_TO_SERVE" | "USAGE_UNIT" | "LABOUR" | "PASS_THROUGH" | null;
            unitCost?: number | null;
        };
        CreateRateTierScheduleRequest: {
            currencyCode: string;
            description?: string | null;
            metricCode: string;
            productExternalId: string;
            /** Format: int32 */
            scheduleVersion?: number | null;
            /** @enum {string} */
            tierModel: "GRADUATED" | "VOLUME" | "STAIRSTEP";
            tiers: components["schemas"]["RateTierDto"][];
            unitOfMeasure?: string | null;
            /** Format: date */
            validFrom: string;
            /** Format: date */
            validTo?: string | null;
        };
        CurrencyRateDto: {
            /** Format: date */
            effectiveFrom?: string | null;
            /** Format: date */
            effectiveTo?: string | null;
            fromCurrency?: string | null;
            /** Format: int64 */
            id?: number | null;
            rate?: number | null;
            toCurrency?: string | null;
            /** Format: int64 */
            version?: number | null;
        };
        CurrencyRateRequest: {
            /** Format: date */
            effectiveFrom: string;
            /** Format: date */
            effectiveTo?: string | null;
            fromCurrency: string;
            rate: number;
            toCurrency: string;
        };
        CustomerCreateRequest: {
            annualRevenue?: number | null;
            /** Format: int32 */
            churnScore?: number | null;
            externalId: string;
            industry?: string | null;
            metadata?: string | null;
            name: string;
            /** @enum {string|null} */
            region?: "NA" | "EMEA" | "APAC" | "LATAM" | null;
            /** @enum {string|null} */
            segment?: "STARTUP" | "SMB" | "MID_MARKET" | "ENTERPRISE" | "STRATEGIC" | null;
            type?: string | null;
        };
        CustomerDto: {
            annualRevenue?: number;
            /** Format: int32 */
            churnScore?: number;
            /** Format: date-time */
            createdAt?: string;
            createdBy?: string;
            externalId?: string;
            /** Format: int64 */
            id?: number;
            industry?: string;
            metadata?: string;
            name?: string;
            /** @enum {string} */
            region?: "NA" | "EMEA" | "APAC" | "LATAM";
            /** @enum {string} */
            segment?: "STARTUP" | "SMB" | "MID_MARKET" | "ENTERPRISE" | "STRATEGIC";
            type?: string;
            /** Format: date-time */
            updatedAt?: string;
            updatedBy?: string;
            uuid?: string;
            /** Format: int64 */
            version?: number;
        };
        CustomerUpdateRequest: {
            annualRevenue?: number | null;
            /** Format: int32 */
            churnScore?: number | null;
            industry?: string | null;
            metadata?: string | null;
            name?: string | null;
            /** @enum {string|null} */
            region?: "NA" | "EMEA" | "APAC" | "LATAM" | null;
            /** @enum {string|null} */
            segment?: "STARTUP" | "SMB" | "MID_MARKET" | "ENTERPRISE" | "STRATEGIC" | null;
            type?: string | null;
        };
        DefinePricingProcedureRequest: {
            name: string;
            procedureKey: string;
            stages: ("LIST_PRICE" | "CONTRACTED_PRICE" | "TIER_VOLUME" | "ADJUSTMENTS" | "MARGIN_GUIDANCE")[];
        };
        EvaluateRateTierRequest: {
            /** Format: date */
            asOfDate?: string | null;
            currencyCode?: string | null;
            estimatedQuantity: number;
            metricCode?: string | null;
            productExternalId?: string | null;
            scheduleUuid?: string | null;
        };
        FinancialMetrics: {
            acv?: number | null;
            arr?: number | null;
            /** Format: int32 */
            churnScore?: number | null;
            clv?: number | null;
            discountRate?: number | null;
            estimatedMarginPct?: number | null;
            exitArr?: number;
            marginFraction?: number;
            marginSource?: string;
            priceMultiplier?: number | null;
            tcv?: number | null;
            totalDiscount?: number | null;
            totalSurcharge?: number | null;
        };
        GuidanceBandDto: {
            bandSetVersion?: string;
            ceilingPct?: number;
            /** Format: date-time */
            createdAt?: string;
            /** Format: date */
            effectiveFrom?: string;
            /** Format: date */
            effectiveTo?: string;
            floorPct?: number;
            /** Format: int64 */
            id?: number;
            productExternalId?: string;
            /** @enum {string} */
            segment?: "STARTUP" | "SMB" | "MID_MARKET" | "ENTERPRISE" | "STRATEGIC";
            targetPct?: number;
            uuid?: string;
            /** Format: int64 */
            version?: number;
            volumeFrom?: number;
            volumeTo?: number;
        };
        GuidanceBandRecordRequest: {
            bandSetVersion: string;
            ceilingPct: number;
            /** Format: date */
            effectiveFrom: string;
            /** Format: date */
            effectiveTo?: string | null;
            floorPct: number;
            productExternalId?: string | null;
            /** @enum {string} */
            segment: "STARTUP" | "SMB" | "MID_MARKET" | "ENTERPRISE" | "STRATEGIC";
            targetPct: number;
            volumeFrom?: number | null;
            volumeTo?: number | null;
        };
        GuidanceBandResolution: {
            band?: components["schemas"]["GuidanceBandDto"] | null;
            /** @enum {string|null} */
            matchedScope?: "PRODUCT" | "SEGMENT" | null;
            reason?: string | null;
        };
        JsonNode: Record<string, never>;
        MaintenancePricingDtosFieldSource: {
            field?: string | null;
            resolvedValue?: string | null;
            sourceId?: string | null;
            /** @enum {string|null} */
            winningRung?: "CLAUSE" | "LINE" | "AGREEMENT" | "ACCOUNT" | "DEFAULT" | null;
        };
        MaintenancePricingDtosMaintenancePricingRequest: {
            /** @enum {string|null} */
            basis?: "LICENCE_NET" | null;
            currencyCode: string;
            /** Format: int32 */
            lapsedDays?: number | null;
            licenceNetUnitPrice: number;
            linkedPerpetualQuantity: number;
            maintenanceQuantity?: number | null;
            newPerpetualQuantity?: number | null;
            priorMaintenanceAnnual?: number | null;
            rungs?: components["schemas"]["MaintenancePricingDtosPolicyRungInput"][] | null;
        };
        MaintenancePricingDtosMaintenancePricingResponse: {
            baseMaintenanceAnnual?: number | null;
            /** @enum {string|null} */
            basis?: "LICENCE_NET" | null;
            currencyCode?: string | null;
            fieldSources?: components["schemas"]["MaintenancePricingDtosFieldSource"][] | null;
            licenceNetUnitPrice?: number | null;
            linkedQuantity?: number | null;
            maintenancePercent?: number | null;
            maintenanceUpliftPct?: number | null;
            priorMaintenanceAnnual?: number | null;
            recalcOnLicenceChange?: boolean;
            reinstatement?: components["schemas"]["MaintenancePricingDtosReinstatementBreakdown"] | null;
            renewedAnnual?: number | null;
            totalDue?: number | null;
            traceDigest?: string | null;
            unitMaintenanceAnnual?: number | null;
            upliftAmount?: number | null;
        };
        MaintenancePricingDtosPolicyRungInput: {
            maintenancePercent?: number | null;
            maintenanceUpliftPct?: number | null;
            recalcOnLicenceChange?: boolean | null;
            reinstatementPolicy?: components["schemas"]["MaintenancePricingDtosReinstatementPolicyInput"] | null;
            /** @enum {string} */
            rung: "CLAUSE" | "LINE" | "AGREEMENT" | "ACCOUNT" | "DEFAULT";
            sourceId?: string | null;
        };
        MaintenancePricingDtosReinstatementBreakdown: {
            backMaintenanceAmount?: number | null;
            /** Format: int32 */
            daysInYear?: number;
            enabled?: boolean;
            feePct?: number | null;
            /** Format: int32 */
            lapsedDays?: number;
            /** Format: int32 */
            maxLapseDays?: number | null;
            reinstatementFeeAmount?: number | null;
            totalReinstatementAmount?: number | null;
        };
        MaintenancePricingDtosReinstatementPolicyInput: {
            /** Format: int32 */
            daysInYear?: number | null;
            enabled?: boolean | null;
            feePct?: number | null;
            /** Format: int32 */
            maxLapseDays?: number | null;
        };
        MinimumSpendAgreement: {
            /** @enum {string|null} */
            billing?: "ARREARS" | "PREPAID" | null;
            /** @enum {string|null} */
            carry?: "CARRY" | "EXPIRE" | null;
            currency?: string | null;
            eligibleSkus?: string[] | null;
            /** Format: date */
            end?: string | null;
            excludedFees?: string[] | null;
            id?: string | null;
            minimum?: number | null;
            /** @enum {string|null} */
            rounding?: "USD_TIER_HALF_UP_V1" | null;
            /** Format: date */
            start?: string | null;
            /** Format: int32 */
            version?: number;
        };
        MinimumSpendCharge: {
            currency?: string | null;
            fee?: string | null;
            id?: string | null;
            scheduleId?: string | null;
            /** Format: int32 */
            scheduleVersion?: number;
            /** Format: date */
            serviceDate?: string | null;
            sku?: string | null;
            tiers?: number[] | null;
        };
        MinimumSpendCredit: {
            amount?: number | null;
            /** Format: date */
            expiresOn?: string | null;
            id?: string | null;
            /** Format: int32 */
            priority?: number;
            /** @enum {string|null} */
            treatment?: "PAYMENT" | "PRICE_REDUCTION" | null;
        };
        MinimumSpendDrawdown: {
            credit?: components["schemas"]["MinimumSpendCredit"] | null;
            expired?: boolean;
            remaining?: number | null;
            used?: number | null;
        };
        MinimumSpendLine: {
            amount?: number | null;
            charge?: components["schemas"]["MinimumSpendCharge"] | null;
            /** @enum {string|null} */
            reason?: "ELIGIBLE" | "WINDOW" | "SKU" | "FEE" | null;
        };
        MinimumSpendResult: {
            carryForward?: components["schemas"]["MinimumSpendCredit"][] | null;
            drawdowns?: components["schemas"]["MinimumSpendDrawdown"][] | null;
            due?: number | null;
            eligibleBilled?: number | null;
            eligibleGross?: number | null;
            excluded?: number | null;
            lines?: components["schemas"]["MinimumSpendLine"][] | null;
            payment?: number | null;
            priceReduction?: number | null;
            remainingMinimum?: number | null;
        };
        PageCostBasisImportSummary: {
            content?: components["schemas"]["CostBasisImportSummary"][];
            empty?: boolean;
            first?: boolean;
            last?: boolean;
            /** Format: int32 */
            number?: number;
            /** Format: int32 */
            numberOfElements?: number;
            pageable?: components["schemas"]["Pageable"];
            /** Format: int32 */
            size?: number;
            sort?: components["schemas"]["Sort"];
            /** Format: int64 */
            totalElements?: number;
            /** Format: int32 */
            totalPages?: number;
        };
        PageCustomerDto: {
            content?: components["schemas"]["CustomerDto"][];
            empty?: boolean;
            first?: boolean;
            last?: boolean;
            /** Format: int32 */
            number?: number;
            /** Format: int32 */
            numberOfElements?: number;
            pageable?: components["schemas"]["Pageable"];
            /** Format: int32 */
            size?: number;
            sort?: components["schemas"]["Sort"];
            /** Format: int64 */
            totalElements?: number;
            /** Format: int32 */
            totalPages?: number;
        };
        PageRuleDto: {
            content?: components["schemas"]["RuleDto"][];
            empty?: boolean;
            first?: boolean;
            last?: boolean;
            /** Format: int32 */
            number?: number;
            /** Format: int32 */
            numberOfElements?: number;
            pageable?: components["schemas"]["Pageable"];
            /** Format: int32 */
            size?: number;
            sort?: components["schemas"]["Sort"];
            /** Format: int64 */
            totalElements?: number;
            /** Format: int32 */
            totalPages?: number;
        };
        PageRuleSetDto: {
            content?: components["schemas"]["RuleSetDto"][];
            empty?: boolean;
            first?: boolean;
            last?: boolean;
            /** Format: int32 */
            number?: number;
            /** Format: int32 */
            numberOfElements?: number;
            pageable?: components["schemas"]["Pageable"];
            /** Format: int32 */
            size?: number;
            sort?: components["schemas"]["Sort"];
            /** Format: int64 */
            totalElements?: number;
            /** Format: int32 */
            totalPages?: number;
        };
        Pageable: {
            /** Format: int64 */
            offset?: number;
            /** Format: int32 */
            pageNumber?: number;
            /** Format: int32 */
            pageSize?: number;
            paged?: boolean;
            sort?: components["schemas"]["Sort"];
            unpaged?: boolean;
        };
        PoolEvidence: {
            adjustment?: number | null;
            bookVersion?: string | null;
            discretionary?: number | null;
            elements?: components["schemas"]["PriceElement"][] | null;
            erosion?: number | null;
            inputHash?: string | null;
            lineId?: string | null;
            members?: string[] | null;
            normalizedQuantity?: number | null;
            procedureKey?: string | null;
            /** Format: int32 */
            procedureVersion?: number;
            reasons?: string[] | null;
            rulesVersion?: string | null;
            /** @enum {string|null} */
            scope?: "LINE" | "BUNDLE" | "QUOTE_GROUP" | "QUOTE" | null;
            source?: string | null;
            tierId?: string | null;
            unit?: string | null;
            version?: string | null;
        };
        PoolLine: {
            bundleId?: string | null;
            channel?: string | null;
            /** Format: date */
            endExclusive?: string | null;
            groupId?: string | null;
            lineId?: string | null;
            /** Format: date */
            start?: string | null;
            version?: string | null;
        };
        PriceElement: {
            advisory?: boolean;
            amount?: number | null;
            description?: string | null;
            ruleId?: string | null;
            ruleName?: string | null;
            runningUnitPrice?: number | null;
            /** @enum {string|null} */
            stage?: "LIST_PRICE" | "CONTRACTED_PRICE" | "TIER_VOLUME" | "ADJUSTMENTS" | "MARGIN_GUIDANCE" | null;
            /** @enum {string|null} */
            stepType?: "PERIOD_SELECTION" | "LIST_PRICE" | "BASE_PRICE" | "DISCOUNT" | "SURCHARGE" | "PARTNER_ADJUSTMENT" | "PRORATION" | "FX_CONVERSION" | "TAX" | "NET_PRICE" | "APPROVAL" | null;
        };
        PriceLinesRequest: {
            configurationHash: string;
            currency: string;
            customerExternalId: string;
            /** Format: int32 */
            durationInMonths: number;
            lines: components["schemas"]["PriceLinesRequestLine"][];
            /** Format: date */
            pricingDate: string;
            quoteExternalId?: string | null;
            region?: string | null;
            subscriptionType?: string | null;
            /** Format: date */
            termStartDate?: string | null;
        };
        PriceLinesRequestLine: {
            billingFrequency?: string | null;
            lineItemType?: string | null;
            pool?: components["schemas"]["PoolLine"];
            productExternalId: string;
            /** Format: int32 */
            quantity: number;
            schedule?: components["schemas"]["RampStep"][] | null;
        };
        PriceLinesResponse: {
            approvalState?: string | null;
            configurationHash?: string | null;
            customerExternalId?: string | null;
            /** Format: int32 */
            durationInMonths?: number;
            explanationCodes?: string[] | null;
            lines?: components["schemas"]["PriceLinesResponseLine"][] | null;
            /** Format: date-time */
            pricedAt?: string | null;
            /** Format: date */
            pricingDate?: string | null;
            pricingId?: string | null;
            quoteExternalId?: string | null;
            total?: components["schemas"]["PriceLinesResponseMoney"] | null;
        };
        PriceLinesResponseLine: {
            finalPrice?: components["schemas"]["PriceLinesResponseMoney"] | null;
            /** Format: int32 */
            lineIndex?: number;
            pool?: components["schemas"]["PoolEvidence"];
            pricedPeriods?: components["schemas"]["PricedPeriod"][] | null;
            productExternalId?: string | null;
            /** Format: int32 */
            quantity?: number;
            steps?: components["schemas"]["PricingWaterfallStep"][] | null;
        };
        PriceLinesResponseMoney: {
            amount?: number | null;
            currency?: string | null;
        };
        PriceOptimizationRequest: {
            currency: string;
            customerExternalId: string;
            /** Format: int32 */
            durationInMonths: number;
            lines: components["schemas"]["PriceOptimizationRequestLine"][];
            /** Format: date */
            pricingDate: string;
            quoteExternalId?: string | null;
            region?: string | null;
            subscriptionType?: string | null;
        };
        PriceOptimizationRequestLine: {
            billingFrequency?: string | null;
            lineItemType?: string | null;
            productExternalId: string;
            /** Format: int32 */
            quantity: number;
        };
        PriceOptimizationResponse: {
            advisory?: boolean;
            currency?: string | null;
            currentPricing?: components["schemas"]["PriceOptimizationResponseCurrentPricing"] | null;
            customerExternalId?: string | null;
            lines?: components["schemas"]["PriceOptimizationResponseLine"][] | null;
            modelVersion?: string | null;
            /** Format: date */
            pricingDate?: string | null;
            quoteExternalId?: string | null;
            recommendationId?: string | null;
            /** Format: date-time */
            recommendedAt?: string | null;
        };
        PriceOptimizationResponseCurrentPricing: {
            approvalState?: string | null;
            approvalTier?: string | null;
            explanationCodes?: string[] | null;
        };
        PriceOptimizationResponseLine: {
            currentUnitPrice?: number | null;
            /** Format: int32 */
            lineIndex?: number;
            listUnitPrice?: number | null;
            noRecommendationReason?: string | null;
            productExternalId?: string | null;
            /** Format: int32 */
            quantity?: number;
            recommendation?: components["schemas"]["PriceRecommendation"] | null;
        };
        PriceRecommendation: {
            confidence?: number | null;
            element?: components["schemas"]["PriceElement"] | null;
            range?: components["schemas"]["PriceRecommendationPriceRange"] | null;
            trace?: components["schemas"]["PriceRecommendationTrace"] | null;
        };
        PriceRecommendationPriceRange: {
            ceilingPrice?: number | null;
            floorPrice?: number | null;
        };
        PriceRecommendationTrace: {
            bandSetVersion?: string | null;
            ceilingPct?: number | null;
            confidenceFactors?: string[] | null;
            /** Format: date */
            costEffectiveFrom?: string | null;
            /** Format: int64 */
            costVersion?: number;
            floorPct?: number | null;
            /** Format: int64 */
            guidanceBandId?: number | null;
            /** @enum {string|null} */
            matchedScope?: "PRODUCT" | "SEGMENT" | null;
            modelVersion?: string | null;
            targetPct?: number | null;
        };
        PricedPeriod: {
            discountRate?: number | null;
            explanationCodes?: string[] | null;
            grossPeriodAmount?: number;
            migrationCredit?: number;
            /** Format: int32 */
            months?: number | null;
            netMonthly?: number | null;
            netUnitPrice?: number | null;
            periodAmount?: number | null;
            /** Format: int32 */
            quantity?: number | null;
            /** Format: int32 */
            sequence?: number | null;
            /** Format: int32 */
            startMonth?: number | null;
            waterfall?: components["schemas"]["PricingWaterfallStep"][] | null;
        };
        PricingAuditEntryDto: {
            configHash?: string | null;
            customerExternalId?: string | null;
            /** Format: date-time */
            executedAt?: string | null;
            executedBy?: string | null;
            /** Format: int64 */
            executionTimeMs?: number | null;
            /** Format: int64 */
            id?: number | null;
            inputSnapshot?: string | null;
            outputSnapshot?: string | null;
            priceBookVersion?: string | null;
            procedureVersion?: string | null;
            quoteExternalId?: string | null;
            /** Format: int64 */
            ruleSetId?: number | null;
            rulesFired?: string | null;
            traceStatus?: string | null;
            uuid?: string | null;
            waterfallTrace?: string | null;
        };
        PricingContext: {
            currency?: string | null;
            customerExternalId?: string | null;
            /** Format: int32 */
            durationInMonths?: number | null;
            lineItems?: components["schemas"]["PricingLineRequest"][] | null;
            metadata?: {
                [key: string]: unknown;
            } | null;
            /** Format: date */
            pricingDate?: string;
            quoteExternalId?: string | null;
            region?: string | null;
            subscriptionType?: string | null;
            /** Format: date */
            termStartDate?: string;
        };
        PricingLineRequest: {
            billingFrequency?: string;
            lineItemType?: string | null;
            listPriceOverride?: number | null;
            metadata?: {
                [key: string]: unknown;
            } | null;
            pool?: components["schemas"]["PoolLine"];
            productExternalId?: string | null;
            /** Format: int32 */
            quantity?: number | null;
            schedule?: components["schemas"]["RampStep"][];
        };
        PricingLineResult: {
            contractedPrice?: components["schemas"]["ContractedUnitPrice"];
            discountAmount?: number | null;
            discountRate?: number | null;
            explanationCodes?: string[] | null;
            finalPrice?: number | null;
            lineItemType?: string | null;
            listPrice?: number | null;
            metadata?: {
                [key: string]: unknown;
            } | null;
            pool?: components["schemas"]["PoolEvidence"];
            pricedPeriods?: components["schemas"]["PricedPeriod"][];
            productExternalId?: string | null;
            /** Format: int32 */
            quantity?: number | null;
            surchargeAmount?: number | null;
            unitPrice?: number | null;
        };
        PricingProcedureDto: {
            /** Format: int64 */
            id?: number | null;
            name?: string | null;
            procedureKey?: string | null;
            /** Format: date-time */
            releasedAt?: string | null;
            stages?: ("LIST_PRICE" | "CONTRACTED_PRICE" | "TIER_VOLUME" | "ADJUSTMENTS" | "MARGIN_GUIDANCE")[] | null;
            /** @enum {string|null} */
            status?: "DRAFT" | "RELEASED" | null;
            uuid?: string | null;
            /** Format: int32 */
            versionNumber?: number;
        };
        PricingResult: {
            approvalState?: string | null;
            approvalTier?: string | null;
            errorMessage?: string | null;
            /** Format: int64 */
            executionTimeMs?: number | null;
            explanationCodes?: string[] | null;
            financialMetrics?: components["schemas"]["FinancialMetrics"] | null;
            lineResults?: components["schemas"]["PricingLineResult"][] | null;
            success?: boolean;
            waterfall?: components["schemas"]["PricingWaterfall"] | null;
        };
        PricingWaterfall: {
            approvalState?: string | null;
            basePrice?: number | null;
            explanationCodes?: string[] | null;
            listPrice?: number | null;
            netPrice?: number | null;
            steps?: components["schemas"]["PricingWaterfallStep"][] | null;
        };
        PricingWaterfallStep: {
            amount?: number | null;
            description?: string | null;
            /** Format: int32 */
            lineIndex?: number;
            productExternalId?: string;
            ruleId?: string | null;
            ruleName?: string | null;
            runningTotal?: number | null;
            /** @enum {string|null} */
            stepType?: "PERIOD_SELECTION" | "LIST_PRICE" | "BASE_PRICE" | "DISCOUNT" | "SURCHARGE" | "PARTNER_ADJUSTMENT" | "PRORATION" | "FX_CONVERSION" | "TAX" | "NET_PRICE" | "APPROVAL" | null;
        };
        RampStep: {
            discountFraction?: number;
            /** Format: int32 */
            months?: number;
            /** @enum {string} */
            priceBasis?: "ABSOLUTE" | "DISCOUNT_FRACTION";
            /** Format: int32 */
            quantity?: number;
            /** Format: int32 */
            sequence?: number;
            /** Format: int32 */
            startMonth?: number;
            unitPrice?: number;
        };
        RateTierBreakdownDto: {
            flatFee?: number | null;
            lowerBound?: number | null;
            quantityInTier?: number | null;
            tierAmount?: number | null;
            /** Format: int32 */
            tierOrder?: number;
            unitRate?: number | null;
            upperBound?: number | null;
        };
        RateTierDto: {
            flatFee?: number | null;
            lowerBound: number;
            /** Format: int32 */
            tierOrder: number;
            unitRate: number;
            upperBound?: number | null;
        };
        RateTierEvaluationResponse: {
            /** Format: date */
            asOfDate?: string | null;
            currencyCode?: string | null;
            effectiveUnitRate?: number | null;
            estimatedQuantity?: number | null;
            metricCode?: string | null;
            priceElements?: components["schemas"]["PriceElement"][] | null;
            productExternalId?: string | null;
            scheduleUuid?: string | null;
            /** Format: int32 */
            scheduleVersion?: number;
            tenantId?: string | null;
            tierBreakdowns?: components["schemas"]["RateTierBreakdownDto"][] | null;
            /** @enum {string|null} */
            tierModel?: "GRADUATED" | "VOLUME" | "STAIRSTEP" | null;
            totalAmount?: number | null;
            traceDigest?: string | null;
            unitOfMeasure?: string | null;
        };
        RateTierEvaluatorTierSpec: {
            flatFee?: number | null;
            lowerBound?: number | null;
            /** Format: int32 */
            tierOrder?: number;
            unitRate?: number | null;
            upperBound?: number | null;
        };
        RateTierScheduleDto: {
            /** Format: date-time */
            createdAt?: string | null;
            currencyCode?: string | null;
            description?: string | null;
            metricCode?: string | null;
            productExternalId?: string | null;
            /** Format: int32 */
            scheduleVersion?: number;
            tenantId?: string | null;
            /** @enum {string|null} */
            tierModel?: "GRADUATED" | "VOLUME" | "STAIRSTEP" | null;
            tiers?: components["schemas"]["RateTierDto"][] | null;
            unitOfMeasure?: string | null;
            uuid?: string | null;
            /** Format: date */
            validFrom?: string | null;
            /** Format: date */
            validTo?: string | null;
        };
        RebateDtosAccrueRebateRequest: {
            /** Format: date */
            activationDate?: string | null;
            contractId?: string | null;
            currency?: string | null;
            eligibleAmount?: number | null;
            idempotencyKey?: string | null;
            partnerId?: string | null;
            /** Format: uuid */
            programId?: string | null;
        };
        RebateDtosCurrencyRebateBalance: {
            /** Format: int64 */
            accrualCount?: number;
            byProgram?: components["schemas"]["RebateDtosProgramBalanceSummary"][] | null;
            currency?: string | null;
            totalAccrued?: number | null;
        };
        RebateDtosDefineRebateProgramRequest: {
            currency?: string | null;
            /** Format: date */
            effectiveFrom?: string | null;
            /** Format: date */
            effectiveTo?: string | null;
            name?: string | null;
            partnerId?: string | null;
            programCode?: string | null;
            ratePct?: number | null;
            /** @enum {string|null} */
            rebateType?: "PERCENT_OF_NET" | "TIERED_VOLUME" | "FLAT_PER_CONTRACT" | null;
            /** @enum {string|null} */
            status?: "DRAFT" | "ACTIVE" | "PAUSED" | "EXPIRED" | null;
            tiers?: components["schemas"]["RebateDtosRebateTier"][] | null;
        };
        RebateDtosPartnerRebateBalanceDto: {
            balancesByCurrency?: components["schemas"]["RebateDtosCurrencyRebateBalance"][] | null;
            partnerId?: string | null;
            tenantId?: string | null;
        };
        RebateDtosProgramBalanceSummary: {
            /** Format: int64 */
            accrualCount?: number;
            accruedTotal?: number | null;
            currency?: string | null;
            programCode?: string | null;
            /** Format: uuid */
            programId?: string | null;
            programName?: string | null;
        };
        RebateDtosRebateAccrualDto: {
            accruedAmount?: number | null;
            /** Format: date-time */
            accruedAt?: string | null;
            appliedRatePct?: number | null;
            contractId?: string | null;
            currency?: string | null;
            eligibleAmount?: number | null;
            /** Format: uuid */
            id?: string | null;
            idempotencyKey?: string | null;
            idempotentReplay?: boolean;
            partnerId?: string | null;
            /** Format: uuid */
            programId?: string | null;
            recordedBy?: string | null;
            tenantId?: string | null;
        };
        RebateDtosRebateProgramDto: {
            /** Format: date-time */
            createdAt?: string | null;
            createdBy?: string | null;
            currency?: string | null;
            /** Format: date */
            effectiveFrom?: string | null;
            /** Format: date */
            effectiveTo?: string | null;
            /** Format: uuid */
            id?: string | null;
            name?: string | null;
            partnerId?: string | null;
            programCode?: string | null;
            ratePct?: number | null;
            /** @enum {string|null} */
            rebateType?: "PERCENT_OF_NET" | "TIERED_VOLUME" | "FLAT_PER_CONTRACT" | null;
            /** @enum {string|null} */
            status?: "DRAFT" | "ACTIVE" | "PAUSED" | "EXPIRED" | null;
            tenantId?: string | null;
            tiers?: components["schemas"]["RebateDtosRebateTier"][] | null;
            /** Format: date-time */
            updatedAt?: string | null;
        };
        RebateDtosRebateTier: {
            maxAmount?: number | null;
            minAmount?: number | null;
            ratePct?: number | null;
        };
        RecordContractedPriceRequest: {
            agreementReference?: string | null;
            allowedAdjustments?: string[] | null;
            /** @enum {string|null} */
            applicationMode?: "FINAL" | "BASE" | null;
            currency: string;
            customerExternalId: string;
            productExternalId: string;
            unitPrice: number;
            /** Format: date */
            validFrom: string;
            /** Format: date */
            validTo?: string | null;
        };
        ReleasePlan: {
            baselineVersion?: string | null;
            book?: string | null;
            candidateVersion?: string | null;
            lines?: components["schemas"]["ReleasePlanLine"][] | null;
            promotionsEnabled?: boolean;
        };
        ReleasePlanAdjustment: {
            exclusiveGroup?: string | null;
            id?: string | null;
            percent?: number | null;
            /** Format: int32 */
            priority?: number;
            type?: string | null;
        };
        ReleasePlanAgreement: {
            allowed?: string[] | null;
            kind?: string | null;
            unitPrice?: number | null;
            version?: string | null;
        };
        ReleasePlanFx: {
            aged?: boolean;
            agedExceptionApproved?: boolean;
            authorized?: boolean;
            foreignList?: number | null;
            /** Format: date */
            from?: string | null;
            rate?: number | null;
            /** Format: date */
            through?: string | null;
            version?: string | null;
        };
        ReleasePlanLine: {
            account?: string | null;
            baseline?: components["schemas"]["ReleasePlanTerms"] | null;
            billingUnit?: string | null;
            bundleGroup?: string | null;
            candidate?: components["schemas"]["ReleasePlanTerms"] | null;
            channel?: string | null;
            currency?: string | null;
            /** Format: date */
            date?: string | null;
            lineId?: string | null;
            period?: string | null;
            quantity?: number | null;
            region?: string | null;
            segment?: string | null;
            sku?: string | null;
            step?: number | null;
        };
        ReleasePlanLock: {
            /** Format: date */
            expiry?: string | null;
            unitPrice?: number | null;
        };
        ReleasePlanPolicy: {
            ceilingPct?: number | null;
            floorPct?: number | null;
            guidanceConfidence?: string | null;
            guidancePct?: number | null;
            source?: string | null;
            unitCost?: number | null;
            version?: string | null;
        };
        ReleasePlanPromotion: {
            /** Format: date */
            expiry?: string | null;
            percent?: number | null;
        };
        ReleasePlanSchedule: {
            id?: string | null;
            /** @enum {string|null} */
            model?: "GRADUATED" | "VOLUME" | "STAIRSTEP" | null;
            tiers?: components["schemas"]["RateTierEvaluatorTierSpec"][] | null;
            /** Format: int32 */
            version?: number;
        };
        ReleasePlanTerms: {
            agreement?: components["schemas"]["ReleasePlanAgreement"] | null;
            /** Format: date */
            effectiveFrom?: string | null;
            fx?: components["schemas"]["ReleasePlanFx"] | null;
            list?: number | null;
            lock?: components["schemas"]["ReleasePlanLock"] | null;
            packSize?: number | null;
            policy?: components["schemas"]["ReleasePlanPolicy"] | null;
            procedure?: string | null;
            promotion?: components["schemas"]["ReleasePlanPromotion"] | null;
            rules?: components["schemas"]["ReleasePlanAdjustment"][] | null;
            rulesVersion?: string | null;
            schedule?: components["schemas"]["ReleasePlanSchedule"] | null;
        };
        ReleaseReport: {
            baselineVersion?: string | null;
            book?: string | null;
            candidateVersion?: string | null;
            currencies?: {
                [key: string]: components["schemas"]["ReleaseReportRow"][];
            } | null;
            digest?: string | null;
            failed?: components["schemas"]["ReleaseReportProblem"][] | null;
            hold?: boolean;
            reason?: string | null;
            reviewer?: string | null;
            /** Format: uuid */
            runId?: string | null;
            skipped?: components["schemas"]["ReleaseReportProblem"][] | null;
        };
        ReleaseReportDraft: {
            caseId?: string | null;
            price?: components["schemas"]["ReleaseReportPrice"] | null;
            /** Format: uuid */
            runId?: string | null;
            status?: string | null;
        };
        ReleaseReportDrop: {
            amount?: number | null;
            previousNet?: number | null;
        };
        ReleaseReportFixture: {
            caseId?: string | null;
            digest?: string | null;
            /** @enum {string|null} */
            outcome?: "SELECTED" | "TIMEOUT" | null;
            /** Format: uuid */
            runId?: string | null;
            version?: string | null;
        };
        ReleaseReportMargin: {
            amount?: number | null;
            guidanceConfidence?: string | null;
            minimumNet?: number | null;
        };
        ReleaseReportPrice: {
            applied?: string[] | null;
            approvals?: string[] | null;
            discretionaryPct?: number | null;
            erosionPct?: number | null;
            margin?: components["schemas"]["ReleaseReportMargin"];
            net?: number | null;
            permitted?: boolean;
            rejected?: string[] | null;
            rounding?: string | null;
            source?: string | null;
            /** Format: int32 */
            tier?: number | null;
            unit?: number | null;
        };
        ReleaseReportProblem: {
            code?: string | null;
            /** Format: date */
            date?: string | null;
            lineId?: string | null;
            period?: string | null;
            quantity?: number | null;
        };
        ReleaseReportReview: {
            digest?: string | null;
            reason?: string | null;
        };
        ReleaseReportRow: {
            approvalsChanged?: boolean;
            baseline?: components["schemas"]["ReleaseReportPrice"] | null;
            candidate?: components["schemas"]["ReleaseReportPrice"] | null;
            caseId?: string | null;
            change?: number | null;
            /** Format: date */
            date?: string | null;
            drop?: components["schemas"]["ReleaseReportDrop"] | null;
            kind?: string | null;
            lineId?: string | null;
            readonly marginChange?: number;
            period?: string | null;
            population?: string | null;
            quantity?: number | null;
            readonly risk?: string;
        };
        RowRejection: {
            component?: string | null;
            detail?: string | null;
            /** Format: int32 */
            line?: number;
            productExternalId?: string | null;
            /** @enum {string|null} */
            reason?: "MALFORMED_ROW" | "MALFORMED_PRODUCT_ID" | "UNKNOWN_COMPONENT" | "MALFORMED_COST" | "NEGATIVE_COST" | "INVALID_CURRENCY" | "MALFORMED_DATE" | "MALFORMED_VERSION" | "MISSING_APPROVER" | "MISSING_BILLING_UNIT" | "UNKNOWN_PRODUCT" | "BILLING_UNIT_MISMATCH" | "DUPLICATE_KEY_IN_FILE" | "INCONSISTENT_GROUP" | "CONFLICTS_WITH_STORED" | "VERSION_CONFLICT" | null;
        };
        RuleCreateRequest: {
            actionSet?: string | null;
            conditionGroup?: string | null;
            conflictPolicy?: string | null;
            content: string;
            description?: string | null;
            explanationCode?: string | null;
            metadata?: string | null;
            name: string;
            /** Format: int32 */
            priority: number;
            /** Format: int64 */
            ruleSetId: number;
            /** @enum {string} */
            ruleType: "PRICING" | "CONFIGURATION" | "APPROVAL" | "RENEWAL" | "RISK";
        };
        RuleDto: {
            actionSet?: string;
            conditionGroup?: string;
            conflictPolicy?: string;
            content?: string;
            /** Format: date-time */
            createdAt?: string;
            createdBy?: string;
            description?: string;
            explanationCode?: string;
            /** Format: int64 */
            id?: number;
            metadata?: string;
            name?: string;
            /** Format: int32 */
            priority?: number;
            /** Format: int64 */
            ruleSetId?: number;
            /** @enum {string} */
            ruleType?: "PRICING" | "CONFIGURATION" | "APPROVAL" | "RENEWAL" | "RISK";
            /** @enum {string} */
            status?: "DRAFT" | "ACTIVE" | "DISABLED";
            /** Format: date-time */
            updatedAt?: string;
            updatedBy?: string;
            uuid?: string;
            /** Format: int64 */
            version?: number;
        };
        RuleImpactDto: {
            activeRuleSet?: boolean;
            /** Format: int64 */
            activeRulesInRuleSet?: number;
            /** Format: int64 */
            pricingExecutionsWithRuleSet?: number;
            /** Format: int64 */
            pricingExecutionsWithRuleSetLast30Days?: number;
            /** Format: int32 */
            priority?: number | null;
            /** Format: int64 */
            ruleId?: number | null;
            ruleName?: string | null;
            /** Format: int64 */
            ruleSetId?: number | null;
            /** @enum {string|null} */
            ruleSetStatus?: "DRAFT" | "ACTIVE" | "DEPRECATED" | "ARCHIVED" | null;
            /** @enum {string|null} */
            ruleStatus?: "DRAFT" | "ACTIVE" | "DISABLED" | null;
            /** @enum {string|null} */
            ruleType?: "PRICING" | "CONFIGURATION" | "APPROVAL" | "RENEWAL" | "RISK" | null;
            /** Format: int64 */
            totalRulesInRuleSet?: number;
        };
        RuleSetCreateRequest: {
            description?: string | null;
            /** Format: date */
            effectiveDate?: string | null;
            engineType?: string | null;
            /** Format: date */
            expirationDate?: string | null;
            name: string;
        };
        RuleSetDto: {
            /** Format: date-time */
            createdAt?: string;
            createdBy?: string;
            description?: string;
            /** Format: date */
            effectiveDate?: string;
            engineType?: string;
            /** Format: date */
            expirationDate?: string;
            /** Format: int64 */
            id?: number;
            name?: string;
            /** Format: int32 */
            ruleSetVersion?: number;
            /** @enum {string} */
            status?: "DRAFT" | "ACTIVE" | "DEPRECATED" | "ARCHIVED";
            /** Format: date-time */
            updatedAt?: string;
            updatedBy?: string;
            uuid?: string;
            /** Format: int64 */
            version?: number;
        };
        RuleSetUpdateRequest: {
            description?: string | null;
            /** Format: date */
            effectiveDate?: string | null;
            /** Format: date */
            expirationDate?: string | null;
            name?: string | null;
        };
        RuleUpdateRequest: {
            actionSet?: string | null;
            conditionGroup?: string | null;
            conflictPolicy?: string | null;
            content?: string | null;
            description?: string | null;
            explanationCode?: string | null;
            metadata?: string | null;
            name?: string | null;
            /** Format: int32 */
            priority?: number | null;
            /** @enum {string|null} */
            ruleType?: "PRICING" | "CONFIGURATION" | "APPROVAL" | "RENEWAL" | "RISK" | null;
        };
        Sort: {
            empty?: boolean;
            sorted?: boolean;
            unsorted?: boolean;
        };
        SspBasis: {
            approvalRef?: string | null;
            /** Format: date */
            asOfDate?: string | null;
            basisId?: string | null;
            contractId?: string | null;
            currencyCode?: string | null;
            lines?: components["schemas"]["SspBasisLine"][] | null;
            originalBasisId?: string | null;
            /** Format: int32 */
            revision?: number;
        };
        SspBasisLine: {
            obligationId?: string | null;
            productExternalId?: string | null;
            segment?: string | null;
            source?: string | null;
            ssp?: number | null;
            unit?: string | null;
            /** Format: date */
            validFrom?: string | null;
            /** Format: date */
            validTo?: string | null;
            version?: string | null;
        };
        SspRequest: {
            contractId: string;
            currencyCode: string;
            expectedBasisId?: string | null;
            inputs: components["schemas"]["SspRequestInputs"];
            original?: components["schemas"]["SspRequestOriginal"] | null;
            /** Format: int32 */
            revision: number;
        };
        SspRequestInputs: {
            /** Format: date */
            asOfDate: string;
            obligations: components["schemas"]["SspRequestObligation"][];
            version: string;
        };
        SspRequestObligation: {
            obligationId: string;
            productExternalId: string;
            segment?: string | null;
            unit: string;
        };
        SspRequestOriginal: {
            basisId: string;
            inputs: components["schemas"]["SspRequestInputs"];
        };
    };
    responses: never;
    parameters: never;
    requestBodies: never;
    headers: never;
    pathItems: never;
}
export type $defs = Record<string, never>;
export interface operations {
    CostBasisImportController_list: {
        parameters: {
            query?: {
                page?: number;
                size?: number;
                sort?: string;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponsePageCostBasisImportSummary"];
                };
            };
        };
    };
    CostBasisImportController_ingest: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseCostBasisImportReport"];
                };
            };
        };
    };
    CostBasisLookupController_find: {
        parameters: {
            query?: {
                effectiveOn?: string;
                pricedOn?: string;
            };
            header?: never;
            path: {
                productExternalId: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseCostBasisView"];
                };
            };
        };
    };
    CustomerController_list: {
        parameters: {
            query?: {
                page?: number;
                size?: number;
                sort?: string;
                segment?: "STARTUP" | "SMB" | "MID_MARKET" | "ENTERPRISE" | "STRATEGIC";
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponsePageCustomerDto"];
                };
            };
        };
    };
    CustomerController_create: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["CustomerCreateRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseCustomerDto"];
                };
            };
        };
    };
    CustomerController_getById: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: number;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseCustomerDto"];
                };
            };
        };
    };
    CustomerController_update: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: number;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["CustomerUpdateRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseCustomerDto"];
                };
            };
        };
    };
    CustomerController_delete: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: number;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            204: {
                headers: {
                    [name: string]: unknown;
                };
                content?: never;
            };
        };
    };
    AmendmentPricePolicyController_evaluate: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["AmendmentPricePolicyDtosAmendmentPricePolicyRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseAmendmentPricePolicyDtosAmendmentPricePolicyResponse"];
                };
            };
        };
    };
    ArrBridgeController_evaluate: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["ArrBridgeDtosArrBridgeEvaluationRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseArrBridgeDtosArrBridgeEvaluationResponse"];
                };
            };
        };
    };
    PricingExecutionController_getAuditTrail: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                quoteExternalId: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseListPricingAuditEntryDto"];
                };
            };
        };
    };
    CommitmentController_preview: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["CommitmentPreviewRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseCommitmentPreviewPreview"];
                };
            };
        };
    };
    ContinuationEvaluateController_evaluate: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["ContinuationEvaluateRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseContinuationEvaluateResponse"];
                };
            };
        };
    };
    ContractedPriceController_record: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["RecordContractedPriceRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseContractedPriceDto"];
                };
            };
        };
    };
    ContractedPriceController_resolve: {
        parameters: {
            query?: {
                customerExternalId?: string;
                productExternalId?: string;
                currency?: string;
                asOf?: string;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseContractedPriceDto"];
                };
            };
        };
    };
    ConversionPricingController_evaluate: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["ConversionPricingDtosConversionPricingRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseConversionPricingDtosConversionPricingResponse"];
                };
            };
        };
    };
    CurrencyRateController_get: {
        parameters: {
            query: {
                from: string;
                to: string;
                asOf?: string;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseCurrencyRateDto"];
                };
            };
        };
    };
    CurrencyRateController_record: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["CurrencyRateRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseCurrencyRateDto"];
                };
            };
        };
    };
    CommercialDecisionController_confirm: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["CommercialDecisionDtosConfirmCommercialDecisionRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseCommercialDecisionDtosCommercialDecisionSnapshotDto"];
                };
            };
        };
    };
    CommercialDecisionController_getById: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseCommercialDecisionDtosCommercialDecisionSnapshotDto"];
                };
            };
        };
    };
    CommercialDecisionController_verifyDigest: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseCommercialDecisionDtosDigestVerificationDto"];
                };
            };
        };
    };
    PricingExecutionController_execute: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["PricingContext"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponsePricingResult"];
                };
            };
        };
    };
    GuidanceBandController_record: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["GuidanceBandRecordRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseGuidanceBandDto"];
                };
            };
        };
    };
    GuidanceBandController_resolve: {
        parameters: {
            query: {
                segment: "STARTUP" | "SMB" | "MID_MARKET" | "ENTERPRISE" | "STRATEGIC";
                productExternalId?: string;
                volume: number;
                asOf?: string;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseGuidanceBandResolution"];
                };
            };
        };
    };
    MaintenancePricingController_evaluate: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["MaintenancePricingDtosMaintenancePricingRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseMaintenancePricingDtosMaintenancePricingResponse"];
                };
            };
        };
    };
    PriceOptimizationController_optimize: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["PriceOptimizationRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponsePriceOptimizationResponse"];
                };
            };
        };
    };
    PriceLinesController_priceLines: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["PriceLinesRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponsePriceLinesResponse"];
                };
            };
        };
    };
    PricingProcedureController_define: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["DefinePricingProcedureRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponsePricingProcedureDto"];
                };
            };
        };
    };
    PricingProcedureController_getReleased: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                procedureKey: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponsePricingProcedureDto"];
                };
            };
        };
    };
    PricingProcedureController_get: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                procedureKey: string;
                versionNumber: number;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponsePricingProcedureDto"];
                };
            };
        };
    };
    PricingProcedureController_release: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                procedureKey: string;
                versionNumber: number;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponsePricingProcedureDto"];
                };
            };
        };
    };
    RateTierController_create: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["CreateRateTierScheduleRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseRateTierScheduleDto"];
                };
            };
        };
    };
    RateTierController_evaluate: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["EvaluateRateTierRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseRateTierEvaluationResponse"];
                };
            };
        };
    };
    RateTierController_resolve: {
        parameters: {
            query?: {
                productExternalId?: string;
                metricCode?: string;
                currencyCode?: string;
                currency?: string;
                asOfDate?: string;
                asOf?: string;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseRateTierScheduleDto"];
                };
            };
        };
    };
    RateTierController_getByUuid: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                uuid: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseRateTierScheduleDto"];
                };
            };
        };
    };
    RebateController_accrueRebate: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["RebateDtosAccrueRebateRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseRebateDtosRebateAccrualDto"];
                };
            };
        };
    };
    RebateController_getPartnerBalance: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                partnerId: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseRebateDtosPartnerRebateBalanceDto"];
                };
            };
        };
    };
    RebateController_listPrograms: {
        parameters: {
            query?: {
                partnerId?: string;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseListRebateDtosRebateProgramDto"];
                };
            };
        };
    };
    RebateController_defineProgram: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["RebateDtosDefineRebateProgramRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseRebateDtosRebateProgramDto"];
                };
            };
        };
    };
    RebateController_getProgram: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseRebateDtosRebateProgramDto"];
                };
            };
        };
    };
    ReleaseCheckController_run: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["ReleasePlan"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseReleaseReport"];
                };
            };
        };
    };
    ReleaseCheckController_read: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseReleaseReport"];
                };
            };
        };
    };
    ReleaseCheckController_draft: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: string;
            };
            cookie?: never;
        };
        requestBody?: {
            content: {
                "application/json": components["schemas"]["ReleaseReportFixture"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseReleaseReportDraft"];
                };
            };
        };
    };
    ReleaseCheckController_replay: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseReleaseReport"];
                };
            };
        };
    };
    ReleaseCheckController_review: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["ReleaseReportReview"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseReleaseReport"];
                };
            };
        };
    };
    PricingExecutionController_simulate: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["PricingContext"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponsePricingResult"];
                };
            };
        };
    };
    PricingExecutionController_simulateBulk: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["BulkPricingSimulationRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseBulkPricingSimulationResponse"];
                };
            };
        };
    };
    SspController_resolve: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["SspRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseSspBasis"];
                };
            };
        };
    };
    CalculationTraceController_replay: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                auditId: number;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseCalculationReplayResult"];
                };
            };
        };
    };
    PricingExecutionController_explainWaterfall: {
        parameters: {
            query?: {
                auditId?: number;
            };
            header?: never;
            path: {
                quoteExternalId: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponsePricingWaterfall"];
                };
            };
        };
    };
    PricingExecutionController_explainWaterfallLine: {
        parameters: {
            query?: {
                auditId?: number;
            };
            header?: never;
            path: {
                quoteExternalId: string;
                lineIndex: number;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponsePricingWaterfall"];
                };
            };
        };
    };
    RuleSetController_list: {
        parameters: {
            query?: {
                page?: number;
                size?: number;
                sort?: string;
                status?: "DRAFT" | "ACTIVE" | "DEPRECATED" | "ARCHIVED";
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponsePageRuleSetDto"];
                };
            };
        };
    };
    RuleSetController_create: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["RuleSetCreateRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseRuleSetDto"];
                };
            };
        };
    };
    RuleSetController_getById: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: number;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseRuleSetDto"];
                };
            };
        };
    };
    RuleSetController_update: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: number;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["RuleSetUpdateRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseRuleSetDto"];
                };
            };
        };
    };
    RuleSetController_delete: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: number;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            204: {
                headers: {
                    [name: string]: unknown;
                };
                content?: never;
            };
        };
    };
    RuleSetController_activate: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: number;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseRuleSetDto"];
                };
            };
        };
    };
    RuleSetController_deprecate: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: number;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseRuleSetDto"];
                };
            };
        };
    };
    RuleController_create: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["RuleCreateRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseRuleDto"];
                };
            };
        };
    };
    RuleController_listByRuleSet: {
        parameters: {
            query?: {
                page?: number;
                size?: number;
                sort?: string;
            };
            header?: never;
            path: {
                ruleSetId: number;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponsePageRuleDto"];
                };
            };
        };
    };
    RuleController_getById: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: number;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseRuleDto"];
                };
            };
        };
    };
    RuleController_update: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: number;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["RuleUpdateRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseRuleDto"];
                };
            };
        };
    };
    RuleController_delete: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: number;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            204: {
                headers: {
                    [name: string]: unknown;
                };
                content?: never;
            };
        };
    };
    RuleController_impact: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: number;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseRuleImpactDto"];
                };
            };
        };
    };
    RuleController_validate: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: number;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseVoid"];
                };
            };
        };
    };
}
type FlattenedDeepRequired<T> = {
    [K in keyof T]-?: FlattenedDeepRequired<T[K] extends unknown[] | undefined | null ? Extract<T[K], unknown[]>[number] : T[K]>;
};
type ReadonlyArray<T> = [
    Exclude<T, undefined>
] extends [
    unknown[]
] ? Readonly<Exclude<T, undefined>> : Readonly<Exclude<T, undefined>[]>;
export const pathsApiV1PricingCustomersGetParametersQuerySegmentValues: ReadonlyArray<FlattenedDeepRequired<paths>["/api/v1/pricing-customers"]["get"]["parameters"]["query"]["segment"]> = ["STARTUP", "SMB", "MID_MARKET", "ENTERPRISE", "STRATEGIC"];
export const pathsApiV1PricingGuidanceBandsResolveGetParametersQuerySegmentValues: ReadonlyArray<FlattenedDeepRequired<paths>["/api/v1/pricing/guidance-bands/resolve"]["get"]["parameters"]["query"]["segment"]> = ["STARTUP", "SMB", "MID_MARKET", "ENTERPRISE", "STRATEGIC"];
export const pathsApiV1RuleSetsGetParametersQueryStatusValues: ReadonlyArray<FlattenedDeepRequired<paths>["/api/v1/rule-sets"]["get"]["parameters"]["query"]["status"]> = ["DRAFT", "ACTIVE", "DEPRECATED", "ARCHIVED"];
export const arrBridgeDtosArrBridgeEvaluationRequestOperationValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["ArrBridgeDtosArrBridgeEvaluationRequest"]["operation"]> = ["AMENDMENT", "RENEWAL", "CONVERSION"];
export const arrBridgeDtosArrBridgeLineInputLineKindValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["ArrBridgeDtosArrBridgeLineInput"]["lineKind"]> = ["RECURRING", "ONE_TIME", "CREDIT", "FEE"];
export const conversionPricingDtosCreditEntryInputTypeValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["ConversionPricingDtosCreditEntryInput"]["type"]> = ["UNUSED_PREPAID", "TRADE_IN_PCT_OF_BOOK", "FIXED"];
export const createRateTierScheduleRequestTierModelValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["CreateRateTierScheduleRequest"]["tierModel"]> = ["GRADUATED", "VOLUME", "STAIRSTEP"];
export const customerDtoRegionValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["CustomerDto"]["region"]> = ["NA", "EMEA", "APAC", "LATAM"];
export const customerDtoSegmentValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["CustomerDto"]["segment"]> = ["STARTUP", "SMB", "MID_MARKET", "ENTERPRISE", "STRATEGIC"];
export const definePricingProcedureRequestStagesValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["DefinePricingProcedureRequest"]["stages"]> = ["LIST_PRICE", "CONTRACTED_PRICE", "TIER_VOLUME", "ADJUSTMENTS", "MARGIN_GUIDANCE"];
export const guidanceBandDtoSegmentValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["GuidanceBandDto"]["segment"]> = ["STARTUP", "SMB", "MID_MARKET", "ENTERPRISE", "STRATEGIC"];
export const guidanceBandRecordRequestSegmentValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["GuidanceBandRecordRequest"]["segment"]> = ["STARTUP", "SMB", "MID_MARKET", "ENTERPRISE", "STRATEGIC"];
export const maintenancePricingDtosPolicyRungInputRungValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["MaintenancePricingDtosPolicyRungInput"]["rung"]> = ["CLAUSE", "LINE", "AGREEMENT", "ACCOUNT", "DEFAULT"];
export const pricingProcedureDtoStagesValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["PricingProcedureDto"]["stages"]> = ["LIST_PRICE", "CONTRACTED_PRICE", "TIER_VOLUME", "ADJUSTMENTS", "MARGIN_GUIDANCE"];
export const rampStepPriceBasisValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["RampStep"]["priceBasis"]> = ["ABSOLUTE", "DISCOUNT_FRACTION"];
export const ruleCreateRequestRuleTypeValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["RuleCreateRequest"]["ruleType"]> = ["PRICING", "CONFIGURATION", "APPROVAL", "RENEWAL", "RISK"];
export const ruleDtoRuleTypeValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["RuleDto"]["ruleType"]> = ["PRICING", "CONFIGURATION", "APPROVAL", "RENEWAL", "RISK"];
export const ruleDtoStatusValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["RuleDto"]["status"]> = ["DRAFT", "ACTIVE", "DISABLED"];
export const ruleSetDtoStatusValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["RuleSetDto"]["status"]> = ["DRAFT", "ACTIVE", "DEPRECATED", "ARCHIVED"];
