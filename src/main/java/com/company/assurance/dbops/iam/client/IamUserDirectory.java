package com.company.assurance.dbops.iam.client;

import java.util.Optional;

import com.company.assurance.dbops.iam.model.IamUser;

public interface IamUserDirectory {
    Optional<IamUser> findById(String userId);
}
