package com.unihub.backend.exception;

public class WorkshopStaffAccessException extends ForbiddenOperationException {
    private final boolean canHandoff;

    public WorkshopStaffAccessException(boolean canHandoff) {
        super(canHandoff ? "Your workshop assignment was revoked. Send offline scans for ADMIN review."
                : "This workshop requires an active staff assignment");
        this.canHandoff = canHandoff;
    }

    public String code() {
        return canHandoff ? "WORKSHOP_STAFF_REVOKED" : "WORKSHOP_STAFF_UNASSIGNED";
    }
}
