package com.opencrm.pricing.procedure;

import java.math.BigDecimal;
import java.util.List;

/**
 * One pipeline stage. Implementations are pure: the output depends only on the arguments, with no repository,
 * clock, random or mutable state.
 */
@FunctionalInterface
public interface PricingStage {

    Output apply(State state, LineInputs inputs);

    /** @param unitPrice running unit price, null until the list stage has run */
    record State(BigDecimal unitPrice, MarginFacts margin) {
        static final State INITIAL = new State(null, null);
    }

    /** The new state and the elements this stage added (empty when it did not apply). */
    record Output(State state, List<PriceElement> elements) {
        public Output {
            elements = List.copyOf(elements);
        }

        static Output unchanged(State state) {
            return new Output(state, List.of());
        }
    }
}
