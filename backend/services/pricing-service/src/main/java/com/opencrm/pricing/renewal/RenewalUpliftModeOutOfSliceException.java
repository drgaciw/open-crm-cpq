package com.opencrm.pricing.renewal;

/** The merged mode is named by the ADR and is not priced by this slice. */
public final class RenewalUpliftModeOutOfSliceException extends IllegalArgumentException {
    @java.io.Serial
    private static final long serialVersionUID = -4454655542239524637L;

    private final RenewalUpliftMode mode;

    public RenewalUpliftModeOutOfSliceException(RenewalUpliftMode mode) {
        super("Mode " + mode + " is outside the ContractedNet UpliftPct slice (DRG-549 owns the mode catalog)");
        this.mode = mode;
    }

    public RenewalUpliftMode mode() {
        return mode;
    }
}
