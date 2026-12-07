package com.opencrm.quote.ramp;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface QuoteRampStepRepository extends JpaRepository<QuoteRampStep, Long> {

    List<QuoteRampStep> findByLineItemIdAndDeletedFalseOrderBySequenceAsc(Long lineItemId);
}
