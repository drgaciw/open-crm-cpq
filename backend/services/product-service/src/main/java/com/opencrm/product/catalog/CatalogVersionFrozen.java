package com.opencrm.product.catalog;

import java.util.List;

/**
 * In-process event published by {@link CatalogPublishService#publish()} once a catalog version and its frozen
 * products are saved, inside the same transaction. DRG-314 BC-18-01 listens to it to record the CATALOG
 * ModelVersion; the catalog does not know who listens.
 */
public record CatalogVersionFrozen(CatalogVersion version, List<CatalogVersionProduct> entries) {
}
