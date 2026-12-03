package com.company.assurance.dbops.security.oauth2;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import org.springframework.core.convert.converter.Converter;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

public final class JwtAuthorityConverter implements Converter<Jwt, Collection<GrantedAuthority>> {

    private static final String SCOPE_CLAIM = "scope";

    private static final Set<String> ALLOWED_AUTHORITIES = Set.of("PROJECT_CREATE", "DATASOURCE_CATALOG_MANAGE", "ACTIVITY_CATALOG_MANAGE");

    private static final Pattern SCOPE_PATTERN = Pattern.compile("[\\x21\\x23-\\x5B\\x5D-\\x7E]+(?: [\\x21\\x23-\\x5B\\x5D-\\x7E]+)*");

    @Override
    public Collection<GrantedAuthority> convert(Jwt jwt) {

        Object claim = jwt.getClaims()
                .get(SCOPE_CLAIM);

        if (!(claim instanceof String scopes) || scopes.isBlank()) {
            return List.of();
        }

        if (!SCOPE_PATTERN.matcher(scopes)
                .matches()) {
            return List.of();
        }

        return Arrays.stream(scopes.split(" "))
                .filter(ALLOWED_AUTHORITIES::contains)
                .distinct()
                .<GrantedAuthority>map(SimpleGrantedAuthority::new)
                .toList();
    }
}
