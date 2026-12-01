package com.company.assurance.dbops.iam.client;

import org.springframework.security.oauth2.client.endpoint.OAuth2ClientCredentialsGrantRequest;
import org.springframework.security.oauth2.client.endpoint.RestClientClientCredentialsTokenResponseClient;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.endpoint.OAuth2AccessTokenResponse;

public final class IamTokenEndpointClient {

    private final ClientRegistration clientRegistration;
    private final RestClientClientCredentialsTokenResponseClient tokenResponseClient;

    public IamTokenEndpointClient(ClientRegistration clientRegistration,
                                  RestClientClientCredentialsTokenResponseClient tokenResponseClient) {

        this.clientRegistration = clientRegistration;
        this.tokenResponseClient = tokenResponseClient;
    }

    public OAuth2AccessTokenResponse requestToken() {

        var grantRequest = new OAuth2ClientCredentialsGrantRequest(clientRegistration);

        return tokenResponseClient.getTokenResponse(grantRequest);
    }
}
