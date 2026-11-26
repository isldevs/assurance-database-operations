package com.company.assurance.dbops.project.exception;

import org.springframework.security.access.AccessDeniedException;

public final class ProjectAccessDeniedException extends AccessDeniedException {

    public ProjectAccessDeniedException() {
        super("Project access denied");
    }
}
