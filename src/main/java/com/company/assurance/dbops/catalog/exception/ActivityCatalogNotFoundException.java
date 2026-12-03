package com.company.assurance.dbops.catalog.exception;

import java.io.Serial;

public final class ActivityCatalogNotFoundException extends RuntimeException {
    @Serial
    private static final long serialVersionUID = 1L;

    public ActivityCatalogNotFoundException() {
        super("Activity catalog definition not found");
    }
}
