package com.opencrm.product.modelversion;

/** One entry of a ChangeSet: the owner's item id (for example a SKU or rule id) and what happened to it. */
public record ChangeItem(String itemId, ChangeKind change) {
}
