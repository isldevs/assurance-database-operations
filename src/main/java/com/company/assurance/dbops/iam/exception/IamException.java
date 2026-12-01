package com.company.assurance.dbops.iam.exception;

import java.util.Objects;

public final class IamException extends RuntimeException {

    private final IamErrorCode code;

    public IamException(IamErrorCode code) {

        super(resolveMessage(code));

        this.code = code;
    }

    public IamErrorCode getCode() {
        return code;
    }

    private static String resolveMessage(IamErrorCode code) {

        Objects.requireNonNull(code, "IAM error code must not be null");

        return switch (code) {
            case INVALID_IAM_USER_ID -> "Invalid IAM user identifier.";

            case IAM_USER_NOT_ELIGIBLE -> "The specified user is not eligible for access.";

            case IAM_AUTHENTICATION_FAILED -> "IAM service authentication failed.";

            case IAM_AUTHORIZATION_FAILED -> "IAM service authorization failed.";

            case IAM_SERVICE_UNAVAILABLE -> "IAM service is temporarily unavailable.";

            case IAM_SERVICE_TIMEOUT -> "IAM service request timed out.";

            case IAM_RATE_LIMITED -> "IAM service request limit exceeded.";

            case IAM_INVALID_RESPONSE -> "IAM service returned an invalid response.";

            case IAM_IDENTITY_MISMATCH -> "IAM service returned an unexpected identity.";
        };
    }
}
