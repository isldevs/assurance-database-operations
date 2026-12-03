package com.company.assurance.dbops.catalog.exception;

import java.io.Serial;

public final class ActivityCatalogConflictException extends RuntimeException {
    @Serial
    private static final long serialVersionUID = 1L;

    public ActivityCatalogConflictException() {
        super("Activity catalog code already exists or cannot be changed");
    }
}
