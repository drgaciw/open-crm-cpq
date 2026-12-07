package com.opencrm.contract.asset;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.List;
import java.util.Optional;

public interface AssetRepository extends JpaRepository<Asset, Long>, JpaSpecificationExecutor<Asset> {

    Optional<Asset> findBySubscriptionIdAndContractLineIdAndDeletedFalse(Long subscriptionId, String contractLineId);

    List<Asset> findBySubscriptionIdAndDeletedFalse(Long subscriptionId);

    List<Asset> findByAccountIdAndDeletedFalse(String accountId);

    List<Asset> findByContractLineIdAndDeletedFalse(String contractLineId);
}
