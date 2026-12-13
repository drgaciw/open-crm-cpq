package com.opencrm.product.familyoffer;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ProductChannelOfferRepository extends JpaRepository<ProductChannelOffer, Long> {

    Optional<ProductChannelOffer> findByIdAndTenantIdAndDeletedFalse(Long id, String tenantId);

    List<ProductChannelOffer> findByTenantIdAndChannelAndMarketAndDeletedFalse(
            String tenantId, String channel, String market);

    Optional<ProductChannelOffer> findByTenantIdAndVariantIdAndOfferCodeAndOfferVersionAndDeletedFalse(
            String tenantId, Long variantId, String offerCode, Integer offerVersion);
}
