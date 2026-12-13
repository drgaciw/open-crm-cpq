// Generated from configuration-engine.openapi.json by npm run contracts:generate.
export interface paths {
    "/api/v1/configurations": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ConfigurationSessionController_listMine"];
        put?: never;
        post: operations["ConfigurationSessionController_create"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/configurations/compare": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ConfigurationSessionController_compare"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/configurations/evaluate": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ConfigurationEvaluateController_evaluate"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/configurations/reconfigure": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ConfigurationSessionController_reconfigureFrom"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/configurations/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ConfigurationSessionController_getById"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/configurations/{id}/cancel": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ConfigurationSessionController_cancel"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/configurations/{id}/complete": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ConfigurationSessionController_complete"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/configurations/{id}/defaults": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ConfigurationSessionController_applyDefaults"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/configurations/{id}/freeze": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ConfigurationSessionController_freeze"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/configurations/{id}/selections": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ConfigurationSessionController_addSelection"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/configurations/{id}/selections/{optionKey}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post?: never;
        delete: operations["ConfigurationSessionController_removeSelection"];
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/configurations/{id}/validate": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ConfigurationSessionController_validate"];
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
        ApiResponseConfigurationComparisonDto: {
            data?: components["schemas"]["ConfigurationComparisonDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseConfigurationSessionDto: {
            data?: components["schemas"]["ConfigurationSessionDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseConfigurationValidationResult: {
            data?: components["schemas"]["ConfigurationValidationResult"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListConfigurationSessionDto: {
            data?: components["schemas"]["ConfigurationSessionDto"][];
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
        ConfigurationComparisonDto: {
            addedSelections?: {
                [key: string]: string;
            };
            catalogVersionChanged?: boolean;
            changedSelections?: {
                [key: string]: components["schemas"]["ConfigurationComparisonDtoValueChange"];
            };
            fromCatalogVersion?: string;
            fromHash?: string;
            fromRuleSetVersion?: string;
            identical?: boolean;
            removedSelections?: {
                [key: string]: string;
            };
            ruleSetChanged?: boolean;
            toCatalogVersion?: string;
            toHash?: string;
            toRuleSetVersion?: string;
        };
        ConfigurationComparisonDtoValueChange: {
            from?: string | null;
            to?: string | null;
        };
        ConfigurationDriftDto: {
            catalogVersionChanged?: boolean;
            currentCatalogVersion?: string;
            currentRuleSetVersion?: string;
            drifted?: boolean;
            previousCatalogVersion?: string;
            previousRuleSetVersion?: string;
            ruleSetChanged?: boolean;
            validAgainstCurrentRules?: boolean;
            violations?: components["schemas"]["ConfigurationViolation"][];
        };
        ConfigurationSessionDto: {
            availableOptionIds?: number[];
            bundleId?: string;
            catalogVersion?: string;
            /** Format: date-time */
            completedAt?: string;
            configurationHash?: string;
            /** Format: date-time */
            createdAt?: string;
            createdBy?: string;
            defaultedOptionKeys?: string[];
            defaultsTruncated?: boolean;
            drift?: components["schemas"]["ConfigurationDriftDto"];
            /** Format: date-time */
            expiresAt?: string;
            /** Format: date-time */
            frozenAt?: string;
            /** Format: int64 */
            id?: number;
            newlyAvailableOptionIds?: number[];
            newlyUnavailableOptionIds?: number[];
            openViolations?: components["schemas"]["ConfigurationViolation"][];
            productId?: string;
            reconfiguredFromHash?: string;
            /** Format: int64 */
            reconfiguredFromSessionId?: number;
            ruleSetVersion?: string;
            selections?: {
                [key: string]: string;
            };
            skippedDefaults?: components["schemas"]["SkippedDefaultDto"][];
            /** @enum {string} */
            status?: "IN_PROGRESS" | "COMPLETED" | "EXPIRED" | "CANCELLED" | "FROZEN";
            tenantId?: string;
            /** Format: date-time */
            updatedAt?: string;
            updatedBy?: string;
            userId?: string;
            uuid?: string;
            valid?: boolean;
            validationErrors?: string;
            /** Format: int64 */
            version?: number;
        };
        ConfigurationValidationResult: {
            valid?: boolean;
            violations?: components["schemas"]["ConfigurationViolation"][];
        };
        ConfigurationViolation: {
            description?: string;
            remediation?: string;
            /** Format: int64 */
            ruleId?: number;
            ruleType?: string;
        };
        SkippedDefaultDto: {
            /** Format: int64 */
            blockedByProductId?: number | null;
            reason?: string | null;
            /** Format: int64 */
            ruleId?: number | null;
            source?: string | null;
            /** Format: int64 */
            sourceProductId?: number | null;
            /** Format: int64 */
            targetProductId?: number | null;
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
    ConfigurationSessionController_listMine: {
        parameters: {
            query?: {
                status?: "IN_PROGRESS" | "COMPLETED" | "EXPIRED" | "CANCELLED" | "FROZEN";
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
                    "application/json": components["schemas"]["ApiResponseListConfigurationSessionDto"];
                };
            };
        };
    };
    ConfigurationSessionController_create: {
        parameters: {
            query?: {
                productId?: string;
                bundleId?: string;
                catalogVersion?: string;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseConfigurationSessionDto"];
                };
            };
        };
    };
    ConfigurationSessionController_compare: {
        parameters: {
            query: {
                fromHash: string;
                toHash: string;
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
                    "application/json": components["schemas"]["ApiResponseConfigurationComparisonDto"];
                };
            };
        };
    };
    ConfigurationEvaluateController_evaluate: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": number[];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseConfigurationValidationResult"];
                };
            };
        };
    };
    ConfigurationSessionController_reconfigureFrom: {
        parameters: {
            query: {
                fromHash: string;
                catalogVersion?: string;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseConfigurationSessionDto"];
                };
            };
        };
    };
    ConfigurationSessionController_getById: {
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
                    "application/json": components["schemas"]["ApiResponseConfigurationSessionDto"];
                };
            };
        };
    };
    ConfigurationSessionController_cancel: {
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
                    "application/json": components["schemas"]["ApiResponseConfigurationSessionDto"];
                };
            };
        };
    };
    ConfigurationSessionController_complete: {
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
                    "application/json": components["schemas"]["ApiResponseConfigurationSessionDto"];
                };
            };
        };
    };
    ConfigurationSessionController_applyDefaults: {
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
                    "application/json": components["schemas"]["ApiResponseConfigurationSessionDto"];
                };
            };
        };
    };
    ConfigurationSessionController_freeze: {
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
                    "application/json": components["schemas"]["ApiResponseConfigurationSessionDto"];
                };
            };
        };
    };
    ConfigurationSessionController_addSelection: {
        parameters: {
            query: {
                optionKey: string;
                optionValue: string;
            };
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
                    "application/json": components["schemas"]["ApiResponseConfigurationSessionDto"];
                };
            };
        };
    };
    ConfigurationSessionController_removeSelection: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: number;
                optionKey: string;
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
                    "application/json": components["schemas"]["ApiResponseConfigurationSessionDto"];
                };
            };
        };
    };
    ConfigurationSessionController_validate: {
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
                    "application/json": components["schemas"]["ApiResponseConfigurationSessionDto"];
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
export const pathsApiV1ConfigurationsGetParametersQueryStatusValues: ReadonlyArray<FlattenedDeepRequired<paths>["/api/v1/configurations"]["get"]["parameters"]["query"]["status"]> = ["IN_PROGRESS", "COMPLETED", "EXPIRED", "CANCELLED", "FROZEN"];
export const configurationSessionDtoStatusValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["ConfigurationSessionDto"]["status"]> = ["IN_PROGRESS", "COMPLETED", "EXPIRED", "CANCELLED", "FROZEN"];
