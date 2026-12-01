package com.company.assurance.dbops.iam.client;

import java.util.Objects;
import java.util.Optional;

import com.company.assurance.dbops.iam.model.IamUser;

public final class Wso2ScimUserDirectory implements IamUserDirectory {

    private final Wso2ScimHttpClient httpClient;
    private final ScimUserResponseParser responseParser;

    public Wso2ScimUserDirectory(Wso2ScimHttpClient httpClient,
                                 ScimUserResponseParser responseParser) {

        this.httpClient = Objects.requireNonNull(httpClient);
        this.responseParser = Objects.requireNonNull(responseParser);
    }

    @Override
    public Optional<IamUser> findById(String userId) {

        var response = httpClient.getUser(userId);

        return responseParser.parse(userId, response);
    }
}
