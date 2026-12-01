package com.company.assurance.dbops.iam.model;

public record IamUser(String id,
                      Boolean active,
                      Boolean accountDisabled,
                      Boolean accountLocked,
                      String accountState) {
}
