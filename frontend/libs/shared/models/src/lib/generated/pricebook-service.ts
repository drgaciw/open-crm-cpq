// Generated from pricebook-service.openapi.json by npm run contracts:generate.
export interface paths {
    "/api/v1/cost-books": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["CostBookController_list"];
        put?: never;
        post: operations["CostBookController_create"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/cost-books/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["CostBookController_getById"];
        put: operations["CostBookController_update"];
        post?: never;
        delete: operations["CostBookController_delete"];
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/cost-books/{id}/cost": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["CostBookController_getCost"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/cost-books/{id}/entries": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["CostBookController_listEntries"];
        put?: never;
        post: operations["CostBookController_createEntry"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/cost-books/{id}/entries/{entryId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["CostBookController_getEntry"];
        put: operations["CostBookController_updateEntry"];
        post?: never;
        delete: operations["CostBookController_deleteEntry"];
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/cost-books/{id}/publish": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["CostBookController_publish"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/price-books": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["PriceBookController_list"];
        put?: never;
        post: operations["PriceBookController_create"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/price-books/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["PriceBookController_getById"];
        put: operations["PriceBookController_update"];
        post?: never;
        delete: operations["PriceBookController_delete"];
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/price-books/{id}/cost": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["PriceBookController_getCost"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/price-books/{id}/entries": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["PriceBookController_listEntries"];
        put?: never;
        post: operations["PriceBookController_createEntry"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/price-books/{id}/entries/{entryId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["PriceBookController_getEntry"];
        put: operations["PriceBookController_updateEntry"];
        post?: never;
        delete: operations["PriceBookController_deleteEntry"];
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/price-books/{id}/list-price": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["PriceBookController_getListPrice"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/price-books/{id}/publish": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["PriceBookController_publish"];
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
        ApiResponseCostBookDto: {
            data?: components["schemas"]["CostBookDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseCostBookEntryDto: {
            data?: components["schemas"]["CostBookEntryDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponsePageCostBookDto: {
            data?: components["schemas"]["PageCostBookDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponsePageCostBookEntryDto: {
            data?: components["schemas"]["PageCostBookEntryDto"];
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
        ApiResponsePagePriceBookDto: {
            data?: components["schemas"]["PagePriceBookDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponsePagePriceBookEntryDto: {
            data?: components["schemas"]["PagePriceBookEntryDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponsePriceBookDto: {
            data?: components["schemas"]["PriceBookDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponsePriceBookEntryDto: {
            data?: components["schemas"]["PriceBookEntryDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponsePriceResolutionDto: {
            data?: components["schemas"]["PriceResolutionDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        CostBookCreateRequest: {
            currency?: string | null;
            /** Format: date */
            effectiveDate?: string | null;
            /** Format: date */
            expirationDate?: string | null;
            name: string;
            region?: string | null;
        };
        CostBookDto: {
            /** Format: date-time */
            createdAt?: string;
            createdBy?: string;
            currency?: string;
            /** Format: date */
            effectiveDate?: string;
            /** Format: date */
            expirationDate?: string;
            /** Format: int64 */
            id?: number;
            name?: string;
            /** Format: date-time */
            publishedAt?: string;
            region?: string;
            /** @enum {string} */
            status?: "DRAFT" | "PUBLISHED";
            /** Format: date-time */
            updatedAt?: string;
            updatedBy?: string;
            uuid?: string;
            /** Format: int64 */
            version?: number;
            /** Format: int32 */
            versionNumber?: number;
        };
        CostBookEntryCreateRequest: {
            cost: number;
            currency?: string | null;
            /** Format: date */
            effectiveEndDate?: string | null;
            /** Format: date */
            effectiveStartDate?: string | null;
            sku: string;
            unitOfMeasure?: string | null;
        };
        CostBookEntryDto: {
            cost?: number;
            /** Format: int64 */
            costBookId?: number;
            /** Format: date-time */
            createdAt?: string;
            createdBy?: string;
            currency?: string;
            /** Format: date */
            effectiveEndDate?: string;
            /** Format: date */
            effectiveStartDate?: string;
            /** Format: int64 */
            id?: number;
            sku?: string;
            unitOfMeasure?: string;
            /** Format: date-time */
            updatedAt?: string;
            updatedBy?: string;
            uuid?: string;
            /** Format: int64 */
            version?: number;
        };
        CostBookEntryUpdateRequest: {
            cost?: number | null;
            currency?: string | null;
            /** Format: date */
            effectiveEndDate?: string | null;
            /** Format: date */
            effectiveStartDate?: string | null;
            sku?: string | null;
            unitOfMeasure?: string | null;
        };
        CostBookUpdateRequest: {
            currency?: string | null;
            /** Format: date */
            effectiveDate?: string | null;
            /** Format: date */
            expirationDate?: string | null;
            name?: string | null;
            region?: string | null;
        };
        PageCostBookDto: {
            content?: components["schemas"]["CostBookDto"][];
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
        PageCostBookEntryDto: {
            content?: components["schemas"]["CostBookEntryDto"][];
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
        PagePriceBookDto: {
            content?: components["schemas"]["PriceBookDto"][];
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
        PagePriceBookEntryDto: {
            content?: components["schemas"]["PriceBookEntryDto"][];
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
        PriceBookCreateRequest: {
            /** Format: int64 */
            costBookId?: number | null;
            currency?: string | null;
            /** Format: date */
            effectiveDate?: string | null;
            /** Format: date */
            expirationDate?: string | null;
            isDefault?: boolean | null;
            name: string;
            region?: string | null;
        };
        PriceBookDto: {
            /** Format: int64 */
            costBookId?: number;
            /** Format: date-time */
            createdAt?: string;
            createdBy?: string;
            currency?: string;
            /** Format: date */
            effectiveDate?: string;
            /** Format: date */
            expirationDate?: string;
            /** Format: int64 */
            id?: number;
            isDefault?: boolean;
            name?: string;
            /** Format: date-time */
            publishedAt?: string;
            region?: string;
            /** @enum {string} */
            status?: "DRAFT" | "PUBLISHED";
            /** Format: date-time */
            updatedAt?: string;
            updatedBy?: string;
            uuid?: string;
            /** Format: int64 */
            version?: number;
            /** Format: int32 */
            versionNumber?: number;
        };
        PriceBookEntryCreateRequest: {
            currency?: string | null;
            /** Format: date */
            effectiveEndDate?: string | null;
            /** Format: date */
            effectiveStartDate?: string | null;
            floorPrice?: number | null;
            listPrice: number;
            productExternalId: string;
            unitOfMeasure?: string | null;
        };
        PriceBookEntryDto: {
            /** Format: date-time */
            createdAt?: string;
            createdBy?: string;
            currency?: string;
            /** Format: date */
            effectiveEndDate?: string;
            /** Format: date */
            effectiveStartDate?: string;
            floorPrice?: number;
            /** Format: int64 */
            id?: number;
            listPrice?: number;
            /** Format: int64 */
            priceBookId?: number;
            productExternalId?: string;
            unitOfMeasure?: string;
            /** Format: date-time */
            updatedAt?: string;
            updatedBy?: string;
            uuid?: string;
            /** Format: int64 */
            version?: number;
        };
        PriceBookEntryUpdateRequest: {
            currency?: string | null;
            /** Format: date */
            effectiveEndDate?: string | null;
            /** Format: date */
            effectiveStartDate?: string | null;
            floorPrice?: number | null;
            listPrice?: number | null;
            productExternalId?: string | null;
            unitOfMeasure?: string | null;
        };
        PriceBookUpdateRequest: {
            clearExpirationDate?: boolean | null;
            clearRegion?: boolean | null;
            /** Format: int64 */
            costBookId?: number | null;
            currency?: string | null;
            /** Format: date */
            effectiveDate?: string | null;
            /** Format: date */
            expirationDate?: string | null;
            isDefault?: boolean | null;
            name?: string | null;
            region?: string | null;
        };
        PriceResolutionDto: {
            amount?: number;
            /** Format: date */
            asOfDate?: string;
            /** Format: int64 */
            bookId?: number;
            currency?: string;
            matched?: boolean;
            sku?: string;
            unitOfMeasure?: string;
        };
        Sort: {
            empty?: boolean;
            sorted?: boolean;
            unsorted?: boolean;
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
    CostBookController_list: {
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
                    "application/json": components["schemas"]["ApiResponsePageCostBookDto"];
                };
            };
        };
    };
    CostBookController_create: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["CostBookCreateRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseCostBookDto"];
                };
            };
        };
    };
    CostBookController_getById: {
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
                    "application/json": components["schemas"]["ApiResponseCostBookDto"];
                };
            };
        };
    };
    CostBookController_update: {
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
                "application/json": components["schemas"]["CostBookUpdateRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseCostBookDto"];
                };
            };
        };
    };
    CostBookController_delete: {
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
    CostBookController_getCost: {
        parameters: {
            query: {
                sku: string;
                currency: string;
                unitOfMeasure?: string;
                asOfDate?: string;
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
                    "application/json": components["schemas"]["ApiResponsePriceResolutionDto"];
                };
            };
        };
    };
    CostBookController_listEntries: {
        parameters: {
            query?: {
                page?: number;
                size?: number;
                sort?: string;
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
                    "application/json": components["schemas"]["ApiResponsePageCostBookEntryDto"];
                };
            };
        };
    };
    CostBookController_createEntry: {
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
                "application/json": components["schemas"]["CostBookEntryCreateRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseCostBookEntryDto"];
                };
            };
        };
    };
    CostBookController_getEntry: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: number;
                entryId: number;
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
                    "application/json": components["schemas"]["ApiResponseCostBookEntryDto"];
                };
            };
        };
    };
    CostBookController_updateEntry: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: number;
                entryId: number;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["CostBookEntryUpdateRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseCostBookEntryDto"];
                };
            };
        };
    };
    CostBookController_deleteEntry: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: number;
                entryId: number;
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
    CostBookController_publish: {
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
                    "application/json": components["schemas"]["ApiResponseCostBookDto"];
                };
            };
        };
    };
    PriceBookController_list: {
        parameters: {
            query?: {
                page?: number;
                size?: number;
                sort?: string;
                region?: string;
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
                    "application/json": components["schemas"]["ApiResponsePagePriceBookDto"];
                };
            };
        };
    };
    PriceBookController_create: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["PriceBookCreateRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponsePriceBookDto"];
                };
            };
        };
    };
    PriceBookController_getById: {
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
                    "application/json": components["schemas"]["ApiResponsePriceBookDto"];
                };
            };
        };
    };
    PriceBookController_update: {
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
                "application/json": components["schemas"]["PriceBookUpdateRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponsePriceBookDto"];
                };
            };
        };
    };
    PriceBookController_delete: {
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
    PriceBookController_getCost: {
        parameters: {
            query: {
                sku: string;
                currency: string;
                unitOfMeasure?: string;
                asOfDate?: string;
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
                    "application/json": components["schemas"]["ApiResponsePriceResolutionDto"];
                };
            };
        };
    };
    PriceBookController_listEntries: {
        parameters: {
            query?: {
                page?: number;
                size?: number;
                sort?: string;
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
                    "application/json": components["schemas"]["ApiResponsePagePriceBookEntryDto"];
                };
            };
        };
    };
    PriceBookController_createEntry: {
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
                "application/json": components["schemas"]["PriceBookEntryCreateRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponsePriceBookEntryDto"];
                };
            };
        };
    };
    PriceBookController_getEntry: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: number;
                entryId: number;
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
                    "application/json": components["schemas"]["ApiResponsePriceBookEntryDto"];
                };
            };
        };
    };
    PriceBookController_updateEntry: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: number;
                entryId: number;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["PriceBookEntryUpdateRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponsePriceBookEntryDto"];
                };
            };
        };
    };
    PriceBookController_deleteEntry: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: number;
                entryId: number;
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
    PriceBookController_getListPrice: {
        parameters: {
            query: {
                sku: string;
                currency: string;
                unitOfMeasure?: string;
                asOfDate?: string;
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
                    "application/json": components["schemas"]["ApiResponsePriceResolutionDto"];
                };
            };
        };
    };
    PriceBookController_publish: {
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
                    "application/json": components["schemas"]["ApiResponsePriceBookDto"];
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
export const costBookDtoStatusValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["CostBookDto"]["status"]> = ["DRAFT", "PUBLISHED"];
export const priceBookDtoStatusValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["PriceBookDto"]["status"]> = ["DRAFT", "PUBLISHED"];
