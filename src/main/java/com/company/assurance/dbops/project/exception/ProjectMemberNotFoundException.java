package com.company.assurance.dbops.project.exception;

public class ProjectMemberNotFoundException extends RuntimeException {

    public ProjectMemberNotFoundException(String projectId,
                                          String memberId) {
        super("Project member not found");
    }
}
