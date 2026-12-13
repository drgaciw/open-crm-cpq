// Generated from document-generation.openapi.json by npm run contracts:generate.
export interface paths {
    "/api/v1/documents/clauses": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ClauseController_list"];
        put?: never;
        post: operations["ClauseController_add"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/documents/clauses/select": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ClauseController_select"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/documents/clauses/versions/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ClauseController_get"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/documents/clauses/versions/{id}/approve": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ClauseController_approve"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/documents/clauses/versions/{id}/retire": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ClauseController_retire"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/documents/clauses/{clauseId}/versions": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ClauseController_revise"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/documents/jobs/quote/{quoteId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["DocumentController_getJobsByQuote"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/documents/jobs/status/{status}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["DocumentController_getJobsByStatus"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/documents/jobs/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["DocumentController_getJobById"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/documents/jobs/{id}/retry": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["DocumentController_retryJob"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/documents/renditions": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["DocumentRenditionController_generate"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/documents/renditions/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["DocumentRenditionController_get"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/documents/renditions/{renditionId}/files": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["RenditionFileController_list"];
        put?: never;
        post: operations["RenditionFileController_render"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/documents/renditions/{renditionId}/files/{fileId}/content": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["RenditionFileController_content"];
        put?: never;
        post?: never;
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
        AddClause: {
            bodyContent: string;
            category: string;
            clauseKey: string;
            condition?: components["schemas"]["ClauseCondition"] | null;
            /** Format: int32 */
            sortOrder?: number;
            title: string;
        };
        ApiResponseClauseDto: {
            data?: components["schemas"]["ClauseDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseDocumentGenerationJobDto: {
            data?: components["schemas"]["DocumentGenerationJobDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseDocumentRenditionDto: {
            data?: components["schemas"]["DocumentRenditionDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListClauseDto: {
            data?: components["schemas"]["ClauseDto"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListDocumentGenerationJobDto: {
            data?: components["schemas"]["DocumentGenerationJobDto"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListRenderedFileDto: {
            data?: components["schemas"]["RenderedFileDto"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListSelectedClauseDto: {
            data?: components["schemas"]["SelectedClauseDto"][];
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
        ApiResponseRenderedFileDto: {
            data?: components["schemas"]["RenderedFileDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ClauseCondition: {
            children?: components["schemas"]["ClauseCondition"][] | null;
            field?: string | null;
            /** @enum {string|null} */
            operator?: "EQUALS" | "IN" | "GT" | "GTE" | "LT" | "LTE" | "EXISTS" | "AND" | "OR" | null;
            value?: Record<string, never> | null;
        };
        ClauseDto: {
            /** Format: date-time */
            approvedAt?: string | null;
            approvedBy?: string | null;
            bodyContent?: string | null;
            category?: string | null;
            /** Format: int64 */
            clauseId?: number | null;
            clauseKey?: string | null;
            condition?: components["schemas"]["ClauseCondition"] | null;
            /** Format: int32 */
            sortOrder?: number;
            /** @enum {string|null} */
            status?: "DRAFT" | "APPROVED" | "RETIRED" | null;
            title?: string | null;
            /** Format: int64 */
            versionId?: number | null;
            /** Format: int32 */
            versionNumber?: number;
        };
        ClauseRevisionRequest: {
            bodyContent: string;
            category: string;
            condition?: components["schemas"]["ClauseCondition"] | null;
            /** Format: int32 */
            sortOrder?: number;
            title: string;
        };
        ClauseSelectionContext: {
            quoteAttributes?: {
                [key: string]: unknown;
            } | null;
            region?: string | null;
            segment?: string | null;
        };
        DocumentGenerationJobDto: {
            /** Format: date-time */
            completedAt?: string;
            /** Format: date-time */
            createdAt?: string;
            customerId?: string;
            /** @enum {string} */
            documentType?: "QUOTE_PDF" | "CONTRACT_PDF" | "ORDER_FORM" | "INVOICE";
            documentUrl?: string;
            errorMessage?: string;
            /** Format: date-time */
            failedAt?: string;
            /** Format: int64 */
            id?: number;
            idempotencyKey?: string;
            quoteId?: string;
            /** Format: int32 */
            retryCount?: number;
            /** Format: date-time */
            startedAt?: string;
            /** @enum {string} */
            status?: "PENDING" | "IN_PROGRESS" | "COMPLETED" | "FAILED";
            /** Format: date-time */
            updatedAt?: string;
            uuid?: string;
            /** Format: int64 */
            version?: number;
        };
        DocumentRenditionDto: {
            documentUrl?: string | null;
            /** Format: int64 */
            id?: number | null;
            /** Format: int64 */
            jobId?: number | null;
            quoteId?: string | null;
            selectedClauses?: components["schemas"]["SelectedClauseDto"][] | null;
            /** @enum {string|null} */
            status?: "PENDING" | "IN_PROGRESS" | "COMPLETED" | "FAILED" | null;
        };
        GenerateRenditionRequest: {
            context: components["schemas"]["ClauseSelectionContext"];
            customerId: string;
            /** @enum {string} */
            documentType: "QUOTE_PDF" | "CONTRACT_PDF" | "ORDER_FORM" | "INVOICE";
            quoteId: string;
        };
        QuoteVersionSnapshot: {
            currency: string;
            customerName: string;
            /** Format: date */
            issueDate: string;
            lines: components["schemas"]["QuoteVersionSnapshotLine"][];
            quoteNumber: string;
            total: number;
            /** Format: date */
            validUntil?: string | null;
        };
        QuoteVersionSnapshotLine: {
            amount: number;
            description: string;
            quantity: number;
            unitPrice: number;
        };
        RenderDocumentRequest: {
            /** @enum {string} */
            format: "PDF" | "DOCX";
            locale: string;
            quote: components["schemas"]["QuoteVersionSnapshot"];
            /** Format: int32 */
            quoteVersion: number;
        };
        RenderedFileDto: {
            /** @enum {string|null} */
            format?: "PDF" | "DOCX" | null;
            /** Format: int64 */
            id?: number | null;
            locale?: string | null;
            quoteId?: string | null;
            /** Format: int32 */
            quoteVersion?: number;
            /** Format: date-time */
            renderedAt?: string | null;
            renderedBy?: string | null;
            /** Format: int64 */
            renditionId?: number | null;
            sha256?: string | null;
            /** Format: int64 */
            sizeBytes?: number;
            snapshotSource?: string | null;
        };
        SelectedClauseDto: {
            bodyContent?: string | null;
            /** Format: int64 */
            clauseId?: number | null;
            clauseKey?: string | null;
            /** Format: int32 */
            sortOrder?: number;
            title?: string | null;
            /** Format: int64 */
            versionId?: number | null;
            /** Format: int32 */
            versionNumber?: number;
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
    ClauseController_list: {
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
                    "application/json": components["schemas"]["ApiResponseListClauseDto"];
                };
            };
        };
    };
    ClauseController_add: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["AddClause"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseClauseDto"];
                };
            };
        };
    };
    ClauseController_select: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["ClauseSelectionContext"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseListSelectedClauseDto"];
                };
            };
        };
    };
    ClauseController_get: {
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
                    "application/json": components["schemas"]["ApiResponseClauseDto"];
                };
            };
        };
    };
    ClauseController_approve: {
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
                    "application/json": components["schemas"]["ApiResponseClauseDto"];
                };
            };
        };
    };
    ClauseController_retire: {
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
                    "application/json": components["schemas"]["ApiResponseClauseDto"];
                };
            };
        };
    };
    ClauseController_revise: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                clauseId: number;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["ClauseRevisionRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseClauseDto"];
                };
            };
        };
    };
    DocumentController_getJobsByQuote: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                quoteId: string;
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
                    "application/json": components["schemas"]["ApiResponseListDocumentGenerationJobDto"];
                };
            };
        };
    };
    DocumentController_getJobsByStatus: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                status: "PENDING" | "IN_PROGRESS" | "COMPLETED" | "FAILED";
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
                    "application/json": components["schemas"]["ApiResponseListDocumentGenerationJobDto"];
                };
            };
        };
    };
    DocumentController_getJobById: {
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
                    "application/json": components["schemas"]["ApiResponseDocumentGenerationJobDto"];
                };
            };
        };
    };
    DocumentController_retryJob: {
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
                    "application/json": components["schemas"]["ApiResponseDocumentGenerationJobDto"];
                };
            };
        };
    };
    DocumentRenditionController_generate: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["GenerateRenditionRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseDocumentRenditionDto"];
                };
            };
        };
    };
    DocumentRenditionController_get: {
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
                    "application/json": components["schemas"]["ApiResponseDocumentRenditionDto"];
                };
            };
        };
    };
    RenditionFileController_list: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                renditionId: number;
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
                    "application/json": components["schemas"]["ApiResponseListRenderedFileDto"];
                };
            };
        };
    };
    RenditionFileController_render: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                renditionId: number;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["RenderDocumentRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseRenderedFileDto"];
                };
            };
        };
    };
    RenditionFileController_content: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                renditionId: number;
                fileId: number;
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
                    "application/octet-stream": string;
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
export const pathsApiV1DocumentsJobsStatusStatusGetParametersPathStatusValues: ReadonlyArray<FlattenedDeepRequired<paths>["/api/v1/documents/jobs/status/{status}"]["get"]["parameters"]["path"]["status"]> = ["PENDING", "IN_PROGRESS", "COMPLETED", "FAILED"];
export const documentGenerationJobDtoDocumentTypeValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["DocumentGenerationJobDto"]["documentType"]> = ["QUOTE_PDF", "CONTRACT_PDF", "ORDER_FORM", "INVOICE"];
export const documentGenerationJobDtoStatusValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["DocumentGenerationJobDto"]["status"]> = ["PENDING", "IN_PROGRESS", "COMPLETED", "FAILED"];
export const generateRenditionRequestDocumentTypeValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["GenerateRenditionRequest"]["documentType"]> = ["QUOTE_PDF", "CONTRACT_PDF", "ORDER_FORM", "INVOICE"];
export const renderDocumentRequestFormatValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["RenderDocumentRequest"]["format"]> = ["PDF", "DOCX"];
