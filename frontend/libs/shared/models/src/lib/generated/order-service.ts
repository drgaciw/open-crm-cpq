// Generated from order-service.openapi.json by npm run contracts:generate.
export interface paths {
    "/api/v1/orders/{orderId}/delivery-audit": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["DeliveryAuditController_getDeliveryAudit"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/orders/{orderId}/licence": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["LicenceDeterminationController_getLicenceRequirement"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/orders/{orderId}/licence/clear": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["LicenceDeterminationController_recordClearance"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/orders/{orderId}/licence/determine": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["LicenceDeterminationController_determineLicence"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/sagas": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["SagaObservabilityController_listSagas"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/sagas/{sagaId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["SagaObservabilityController_getSagaDetail"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/sagas/{sagaId}/compensate": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["SagaObservabilityController_compensateSaga"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/sagas/{sagaId}/resume": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["SagaObservabilityController_resumeSaga"];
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
        ApiResponseListDeliveryAuditEntry: {
            data?: components["schemas"]["DeliveryAuditEntry"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseOrderLicenceDetermination: {
            data?: components["schemas"]["OrderLicenceDetermination"];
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
        ApiResponseSagaObservabilityDtosSagaDashboardResponse: {
            data?: components["schemas"]["SagaObservabilityDtosSagaDashboardResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseSagaObservabilityDtosSagaDetailDto: {
            data?: components["schemas"]["SagaObservabilityDtosSagaDetailDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        DeliveryAuditEntry: {
            actorId?: string | null;
            detail?: string | null;
            evidenceHash?: string | null;
            /** Format: uuid */
            id?: string | null;
            /** @enum {string|null} */
            milestone?: "DISPATCHED" | "PNR_CROSSED" | "DELIVERED" | "FAILED" | "COMPENSATED" | "CHANGE_ORDER_CREATED" | "IN_FLIGHT_REVISED" | "ORDER_FULFILLED" | null;
            /** Format: uuid */
            orderId?: string | null;
            /** Format: uuid */
            orderLineId?: string | null;
            /** Format: date-time */
            recordedAt?: string | null;
            tenantId?: string | null;
        };
        LicenceDeterminationControllerClearLicencePayload: {
            licenceReference?: string | null;
        };
        LicenceDeterminationControllerDetermineLicencePayload: {
            destinationCountry?: string | null;
            items?: components["schemas"]["LicenceItem"][] | null;
            /** Format: uuid */
            sagaId?: string | null;
        };
        LicenceItem: {
            classificationCode?: string | null;
            eccn?: string | null;
            endUse?: string | null;
            productId?: string | null;
        };
        OrderLicenceDetermination: {
            authority?: string | null;
            classificationCode?: string | null;
            /** Format: date-time */
            clearedAt?: string | null;
            clearedBy?: string | null;
            destinationCountry?: string | null;
            /** Format: date-time */
            determinedAt?: string | null;
            eccn?: string | null;
            explanation?: string | null;
            /** Format: uuid */
            id?: string | null;
            licenceReference?: string | null;
            licenceType?: string | null;
            matchedRuleCode?: string | null;
            /** Format: uuid */
            orderId?: string | null;
            /** Format: uuid */
            sagaId?: string | null;
            /** @enum {string|null} */
            status?: "CLEAR" | "LICENCE_REQUIRED" | "CLEARED_BY_LICENCE" | null;
            tenantId?: string | null;
        };
        SagaObservabilityDtosSagaDashboardResponse: {
            /** Format: int64 */
            compensatingCount?: number;
            /** Format: int64 */
            inFlightCount?: number;
            sagas?: components["schemas"]["SagaObservabilityDtosSagaSummaryDto"][] | null;
            /** Format: int64 */
            stuckAlertThresholdSeconds?: number;
            /** Format: int64 */
            stuckCount?: number;
        };
        SagaObservabilityDtosSagaDetailDto: {
            compensatedSteps?: ("CREATE_CONTRACT" | "SUBMIT_ORDER" | "CREATE_BILLING_SCHEDULE" | "IDENTIFY_OBLIGATIONS")[] | null;
            /** Format: int32 */
            compensationAttempt?: number;
            /** @enum {string|null} */
            compensationStep?: "CREATE_CONTRACT" | "SUBMIT_ORDER" | "CREATE_BILLING_SCHEDULE" | "IDENTIFY_OBLIGATIONS" | null;
            /** Format: date-time */
            completedAt?: string | null;
            completedSteps?: ("CREATE_CONTRACT" | "SUBMIT_ORDER" | "CREATE_BILLING_SCHEDULE" | "IDENTIFY_OBLIGATIONS")[] | null;
            correlationId?: string | null;
            /** Format: date-time */
            createdAt?: string | null;
            /** Format: int32 */
            currentAttempt?: number;
            /** @enum {string|null} */
            currentStep?: "CREATE_CONTRACT" | "SUBMIT_ORDER" | "CREATE_BILLING_SCHEDULE" | "IDENTIFY_OBLIGATIONS" | null;
            /** Format: date-time */
            deadlineAt?: string | null;
            /** @enum {string|null} */
            holdReason?: "MISSING_SOURCE_DATA" | "EXPORT_LICENCE" | "CREDIT" | "UNMAPPED_PRODUCT" | "MISSING_PROVISIONING_DATA" | "MANUAL" | null;
            /** Format: uuid */
            id?: string | null;
            lastError?: string | null;
            /** @enum {string|null} */
            preHoldState?: "RUNNING" | "ON_HOLD" | "COMPENSATING" | "COMPLETED" | "COMPENSATED" | "NEEDS_ATTENTION" | null;
            quoteId?: string | null;
            /** Format: date-time */
            retryReadyAt?: string | null;
            sagaType?: string | null;
            skippedSteps?: ("CREATE_CONTRACT" | "SUBMIT_ORDER" | "CREATE_BILLING_SCHEDULE" | "IDENTIFY_OBLIGATIONS")[] | null;
            /** @enum {string|null} */
            state?: "RUNNING" | "ON_HOLD" | "COMPENSATING" | "COMPLETED" | "COMPENSATED" | "NEEDS_ATTENTION" | null;
            stepLogs?: components["schemas"]["SagaObservabilityDtosSagaStepLogDto"][] | null;
            stuck?: boolean;
            /** Format: int64 */
            stuckDurationSeconds?: number;
            tenantId?: string | null;
            /** Format: date-time */
            updatedAt?: string | null;
        };
        SagaObservabilityDtosSagaManualActionRequest: {
            reason?: string | null;
        };
        SagaObservabilityDtosSagaStepLogDto: {
            actor?: string | null;
            /** Format: int32 */
            attempt?: number;
            causationId?: string | null;
            /** Format: uuid */
            commandId?: string | null;
            commandName?: string | null;
            correlationId?: string | null;
            /** Format: date-time */
            createdAt?: string | null;
            /** @enum {string|null} */
            direction?: "FORWARD" | "COMPENSATION" | "LIFECYCLE" | null;
            errorMessage?: string | null;
            /** Format: uuid */
            id?: string | null;
            /** @enum {string|null} */
            outcome?: "DISPATCHED" | "SUCCEEDED" | "REJECTED" | "TIMED_OUT" | "RETRY_SCHEDULED" | "SKIPPED" | "COMPENSATION_STARTED" | "COMPENSATED" | "COMPENSATION_FAILED" | "PARKED" | "HELD" | "HOLD_RELEASED" | "MANUAL_RESUMED" | "MANUAL_COMPENSATION_TRIGGERED" | null;
            reason?: string | null;
            /** @enum {string|null} */
            step?: "CREATE_CONTRACT" | "SUBMIT_ORDER" | "CREATE_BILLING_SCHEDULE" | "IDENTIFY_OBLIGATIONS" | null;
            /** @enum {string|null} */
            stepClass?: "COMPENSATABLE" | "PIVOT" | "RETRIABLE" | null;
        };
        SagaObservabilityDtosSagaSummaryDto: {
            compensatedSteps?: ("CREATE_CONTRACT" | "SUBMIT_ORDER" | "CREATE_BILLING_SCHEDULE" | "IDENTIFY_OBLIGATIONS")[] | null;
            /** Format: int32 */
            compensationAttempt?: number;
            /** @enum {string|null} */
            compensationStep?: "CREATE_CONTRACT" | "SUBMIT_ORDER" | "CREATE_BILLING_SCHEDULE" | "IDENTIFY_OBLIGATIONS" | null;
            /** Format: date-time */
            completedAt?: string | null;
            completedSteps?: ("CREATE_CONTRACT" | "SUBMIT_ORDER" | "CREATE_BILLING_SCHEDULE" | "IDENTIFY_OBLIGATIONS")[] | null;
            correlationId?: string | null;
            /** Format: date-time */
            createdAt?: string | null;
            /** Format: int32 */
            currentAttempt?: number;
            /** @enum {string|null} */
            currentStep?: "CREATE_CONTRACT" | "SUBMIT_ORDER" | "CREATE_BILLING_SCHEDULE" | "IDENTIFY_OBLIGATIONS" | null;
            /** Format: date-time */
            deadlineAt?: string | null;
            /** @enum {string|null} */
            holdReason?: "MISSING_SOURCE_DATA" | "EXPORT_LICENCE" | "CREDIT" | "UNMAPPED_PRODUCT" | "MISSING_PROVISIONING_DATA" | "MANUAL" | null;
            /** Format: uuid */
            id?: string | null;
            lastError?: string | null;
            quoteId?: string | null;
            /** Format: date-time */
            retryReadyAt?: string | null;
            sagaType?: string | null;
            skippedSteps?: ("CREATE_CONTRACT" | "SUBMIT_ORDER" | "CREATE_BILLING_SCHEDULE" | "IDENTIFY_OBLIGATIONS")[] | null;
            /** @enum {string|null} */
            state?: "RUNNING" | "ON_HOLD" | "COMPENSATING" | "COMPLETED" | "COMPENSATED" | "NEEDS_ATTENTION" | null;
            /** Format: int32 */
            stepLogCount?: number;
            stuck?: boolean;
            /** Format: int64 */
            stuckDurationSeconds?: number;
            tenantId?: string | null;
            /** Format: date-time */
            updatedAt?: string | null;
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
    DeliveryAuditController_getDeliveryAudit: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                orderId: string;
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
                    "application/json": components["schemas"]["ApiResponseListDeliveryAuditEntry"];
                };
            };
        };
    };
    LicenceDeterminationController_getLicenceRequirement: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                orderId: string;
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
                    "application/json": components["schemas"]["ApiResponseOrderLicenceDetermination"];
                };
            };
        };
    };
    LicenceDeterminationController_recordClearance: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                orderId: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["LicenceDeterminationControllerClearLicencePayload"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseOrderLicenceDetermination"];
                };
            };
        };
    };
    LicenceDeterminationController_determineLicence: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                orderId: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["LicenceDeterminationControllerDetermineLicencePayload"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseOrderLicenceDetermination"];
                };
            };
        };
    };
    SagaObservabilityController_listSagas: {
        parameters: {
            query?: {
                state?: "RUNNING" | "ON_HOLD" | "COMPENSATING" | "COMPLETED" | "COMPENSATED" | "NEEDS_ATTENTION";
                stuckOnly?: boolean;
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
                    "application/json": components["schemas"]["ApiResponseSagaObservabilityDtosSagaDashboardResponse"];
                };
            };
        };
    };
    SagaObservabilityController_getSagaDetail: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                sagaId: string;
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
                    "application/json": components["schemas"]["ApiResponseSagaObservabilityDtosSagaDetailDto"];
                };
            };
        };
    };
    SagaObservabilityController_compensateSaga: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                sagaId: string;
            };
            cookie?: never;
        };
        requestBody?: {
            content: {
                "application/json": components["schemas"]["SagaObservabilityDtosSagaManualActionRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseSagaObservabilityDtosSagaDetailDto"];
                };
            };
        };
    };
    SagaObservabilityController_resumeSaga: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                sagaId: string;
            };
            cookie?: never;
        };
        requestBody?: {
            content: {
                "application/json": components["schemas"]["SagaObservabilityDtosSagaManualActionRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseSagaObservabilityDtosSagaDetailDto"];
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
export const pathsApiV1SagasGetParametersQueryStateValues: ReadonlyArray<FlattenedDeepRequired<paths>["/api/v1/sagas"]["get"]["parameters"]["query"]["state"]> = ["RUNNING", "ON_HOLD", "COMPENSATING", "COMPLETED", "COMPENSATED", "NEEDS_ATTENTION"];
export const sagaObservabilityDtosSagaDetailDtoCompensatedStepsValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["SagaObservabilityDtosSagaDetailDto"]["compensatedSteps"]> = ["CREATE_CONTRACT", "SUBMIT_ORDER", "CREATE_BILLING_SCHEDULE", "IDENTIFY_OBLIGATIONS"];
export const sagaObservabilityDtosSagaDetailDtoCompletedStepsValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["SagaObservabilityDtosSagaDetailDto"]["completedSteps"]> = ["CREATE_CONTRACT", "SUBMIT_ORDER", "CREATE_BILLING_SCHEDULE", "IDENTIFY_OBLIGATIONS"];
export const sagaObservabilityDtosSagaDetailDtoSkippedStepsValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["SagaObservabilityDtosSagaDetailDto"]["skippedSteps"]> = ["CREATE_CONTRACT", "SUBMIT_ORDER", "CREATE_BILLING_SCHEDULE", "IDENTIFY_OBLIGATIONS"];
export const sagaObservabilityDtosSagaSummaryDtoCompensatedStepsValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["SagaObservabilityDtosSagaSummaryDto"]["compensatedSteps"]> = ["CREATE_CONTRACT", "SUBMIT_ORDER", "CREATE_BILLING_SCHEDULE", "IDENTIFY_OBLIGATIONS"];
export const sagaObservabilityDtosSagaSummaryDtoCompletedStepsValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["SagaObservabilityDtosSagaSummaryDto"]["completedSteps"]> = ["CREATE_CONTRACT", "SUBMIT_ORDER", "CREATE_BILLING_SCHEDULE", "IDENTIFY_OBLIGATIONS"];
export const sagaObservabilityDtosSagaSummaryDtoSkippedStepsValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["SagaObservabilityDtosSagaSummaryDto"]["skippedSteps"]> = ["CREATE_CONTRACT", "SUBMIT_ORDER", "CREATE_BILLING_SCHEDULE", "IDENTIFY_OBLIGATIONS"];
