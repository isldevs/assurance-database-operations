package com.company.assurance.dbops.iam.config;

import java.net.http.HttpClient;

import javax.net.ssl.SSLParameters;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.http.converter.FormHttpMessageConverter;
import org.springframework.security.oauth2.client.endpoint.RestClientClientCredentialsTokenResponseClient;
import org.springframework.security.oauth2.client.http.OAuth2ErrorResponseErrorHandler;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.endpoint.DefaultMapOAuth2AccessTokenResponseConverter;
import org.springframework.security.oauth2.core.http.converter.OAuth2AccessTokenResponseHttpMessageConverter;
import org.springframework.web.client.RestClient;

import com.company.assurance.dbops.iam.client.IamAccessTokenManager;
import com.company.assurance.dbops.iam.client.IamTokenEndpointClient;
import com.company.assurance.dbops.iam.client.IamUserDirectory;
import com.company.assurance.dbops.iam.client.ScimUserResponseParser;
import com.company.assurance.dbops.iam.client.Wso2ScimHttpClient;
import com.company.assurance.dbops.iam.client.Wso2ScimUserDirectory;
import com.company.assurance.dbops.iam.exception.IamErrorCode;
import com.company.assurance.dbops.iam.exception.IamException;

@Configuration(proxyBeanMethods = false)
@Profile({"uat", "stage", "prod"})
@EnableConfigurationProperties(IamProperties.class)
public class IamClientConfiguration {

    public static final String REGISTRATION_ID = "dbops-iam-directory";
    public static final String REQUIRED_SCOPE = "internal_user_mgt_view";

    @Bean(destroyMethod = "close")
    public HttpClient iamHttpClient(IamProperties properties,
                                    SslBundles sslBundles) {

        var sslBundle = sslBundles.getBundle(properties.sslBundle());

        var sslContext = sslBundle.createSslContext();

        var sslParameters = new SSLParameters();

        sslParameters.setProtocols(new String[]{"TLSv1.3", "TLSv1.2"});

        sslParameters.setEndpointIdentificationAlgorithm("HTTPS");

        return HttpClient.newBuilder()
                .sslContext(sslContext)
                .sslParameters(sslParameters)
                .connectTimeout(properties.connectTimeout())
                .followRedirects(HttpClient.Redirect.NEVER)
                .version(HttpClient.Version.HTTP_1_1)
                .build();
    }

    @Bean
    public IamTokenEndpointClient iamTokenEndpointClient(IamProperties properties,
                                                         @Qualifier("iamHttpClient") HttpClient httpClient) {

        var requestFactory = new JdkClientHttpRequestFactory(httpClient);

        requestFactory.setReadTimeout(properties.readTimeout());

        return createTokenEndpointClient(properties,
                                         RestClient.builder()
                                                 .requestFactory(requestFactory));
    }

    @Bean
    public IamAccessTokenManager iamAccessTokenManager(IamTokenEndpointClient tokenEndpointClient,
                                                       IamProperties properties) {

        return new IamAccessTokenManager(tokenEndpointClient,
                                         properties);
    }

    @Bean
    public Wso2ScimHttpClient wso2ScimHttpClient(@Qualifier("iamHttpClient") HttpClient httpClient,
                                                 IamAccessTokenManager tokenManager,
                                                 IamProperties properties) {

        return new Wso2ScimHttpClient(httpClient,
                                      tokenManager,
                                      properties);
    }

    @Bean
    public IamUserDirectory iamUserDirectory(Wso2ScimHttpClient httpClient) {

        return new Wso2ScimUserDirectory(httpClient,
                                         new ScimUserResponseParser());
    }

    IamTokenEndpointClient createTokenEndpointClient(IamProperties properties,
                                                     RestClient.Builder restClientBuilder) {

        var tokenConverter = createTokenResponseConverter();

        var restClient = restClientBuilder.configureMessageConverters(converters -> {
            converters.disableDefaults();

            converters.addCustomConverter(new FormHttpMessageConverter());

            converters.addCustomConverter(tokenConverter);
        })
                .defaultStatusHandler(HttpStatusCode::is3xxRedirection,
                                      (_,
                                       _) -> {
                                          throw new IamException(IamErrorCode.IAM_INVALID_RESPONSE);
                                      })
                .defaultStatusHandler(status -> status.value() == 401,
                                      (_,
                                       _) -> {
                                          throw new IamException(IamErrorCode.IAM_AUTHENTICATION_FAILED);
                                      })
                .defaultStatusHandler(status -> status.value() == 403,
                                      (_,
                                       _) -> {
                                          throw new IamException(IamErrorCode.IAM_AUTHORIZATION_FAILED);
                                      })
                .defaultStatusHandler(status -> status.value() == 429,
                                      (_,
                                       _) -> {
                                          throw new IamException(IamErrorCode.IAM_RATE_LIMITED);
                                      })
                .defaultStatusHandler(status -> status.value() == 408 || status.value() == 504,
                                      (_,
                                       _) -> {
                                          throw new IamException(IamErrorCode.IAM_SERVICE_TIMEOUT);
                                      })
                .defaultStatusHandler(HttpStatusCode::is5xxServerError,
                                      (_,
                                       _) -> {
                                          throw new IamException(IamErrorCode.IAM_SERVICE_UNAVAILABLE);
                                      })
                .defaultStatusHandler(new OAuth2ErrorResponseErrorHandler())
                .build();

        var tokenResponseClient = new RestClientClientCredentialsTokenResponseClient();

        tokenResponseClient.setRestClient(restClient);

        return new IamTokenEndpointClient(createClientRegistration(properties),
                                          tokenResponseClient);
    }

    private ClientRegistration createClientRegistration(IamProperties properties) {

        return ClientRegistration.withRegistrationId(REGISTRATION_ID)
                .clientName("DBOPS IAM Directory Reader")
                .clientId(properties.clientId())
                .clientSecret(properties.clientSecret())
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
                .issuerUri(properties.issuerUri()
                        .toString())
                .tokenUri(properties.tokenUri()
                        .toString())
                .scope(REQUIRED_SCOPE)
                .build();
    }

    private OAuth2AccessTokenResponseHttpMessageConverter createTokenResponseConverter() {

        var converter = new OAuth2AccessTokenResponseHttpMessageConverter();

        var delegate = new DefaultMapOAuth2AccessTokenResponseConverter();

        converter.setAccessTokenResponseConverter(parameters -> {
            Object scope = parameters.get("scope");

            if (!(scope instanceof String grantedScope) || !REQUIRED_SCOPE.equals(grantedScope.strip())) {

                throw new IamException(IamErrorCode.IAM_AUTHORIZATION_FAILED);
            }

            Object tokenType = parameters.get("token_type");

            if (!(tokenType instanceof String type) || !"Bearer".equalsIgnoreCase(type)) {

                throw new IamException(IamErrorCode.IAM_INVALID_RESPONSE);
            }

            Object accessToken = parameters.get("access_token");

            if (!(accessToken instanceof String token) || token.isBlank()) {

                throw new IamException(IamErrorCode.IAM_INVALID_RESPONSE);
            }

            Object expiresIn = parameters.get("expires_in");

            if (expiresIn == null) {
                throw new IamException(IamErrorCode.IAM_INVALID_RESPONSE);
            }

            try {
                if (Long.parseLong(expiresIn.toString()) <= 0) {
                    throw new IamException(IamErrorCode.IAM_INVALID_RESPONSE);
                }

            } catch (NumberFormatException exception) {

                throw new IamException(IamErrorCode.IAM_INVALID_RESPONSE);
            }

            if (parameters.containsKey("refresh_token")) {
                throw new IamException(IamErrorCode.IAM_INVALID_RESPONSE);
            }

            return delegate.convert(parameters);
        });

        return converter;
    }
}
