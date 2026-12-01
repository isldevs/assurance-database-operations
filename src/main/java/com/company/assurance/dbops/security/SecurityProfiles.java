package com.company.assurance.dbops.security;

public final class SecurityProfiles {

    public static final String DEV = "dev";
    public static final String UAT = "uat";
    public static final String STAGE = "stage";
    public static final String PROD = "prod";

    public static final String TEST = "test";
    public static final String OAUTH2_TEST = "oauth2-test";
    public static final String METADATA_MIGRATION = "metadata-migration";

    private static final String NO_LEGACY_PROFILES = "!local & !oauth2 & !wso2 & !sit & !production";

    private static final String NO_DEPLOYMENT_PROFILES = "!dev & !uat & !stage & !prod";

    public static final String BASIC_AUTH = "dev & !uat & !stage & !prod & !test & !oauth2-test & " + NO_LEGACY_PROFILES;

    public static final String JWT_AUTH = "((uat & !stage & !prod) | " + "(stage & !uat & !prod) | " + "(prod & !uat & !stage)) " + "& !dev & !test & !oauth2-test & " + NO_LEGACY_PROFILES;

    public static final String TEST_AUTH = "test & !oauth2-test & " + NO_DEPLOYMENT_PROFILES + " & " + NO_LEGACY_PROFILES;

    public static final String JWT_TEST_AUTH = "oauth2-test & !test & " + NO_DEPLOYMENT_PROFILES + " & " + NO_LEGACY_PROFILES;

    public static final String JWT_ENABLED = "(" + JWT_AUTH + ") | (" + JWT_TEST_AUTH + ")";

    public static final String DENY_ALL = "!(" + BASIC_AUTH + ") & " + "!(" + JWT_ENABLED + ") & " + "!(" + TEST_AUTH + ")";

    private SecurityProfiles() {
    }
}
