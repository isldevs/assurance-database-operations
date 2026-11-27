package com.company.assurance.dbops.security.oauth2;

import java.util.Collection;
import java.util.List;
import java.util.Set;

import org.springframework.core.convert.converter.Converter;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

public final class JwtAuthorityConverter implements Converter<Jwt, Collection<GrantedAuthority>> {

    private static final String AUTHORITIES_CLAIM = "authorities";

    private static final Set<String> ALLOWED_AUTHORITIES = Set.of("PROJECT_CREATE", "DATASOURCE_CATALOG_MANAGE");

    @Override
    public Collection<GrantedAuthority> convert(Jwt jwt) {

        Object claim = jwt.getClaims()
                .get(AUTHORITIES_CLAIM);

        if (!(claim instanceof Collection<?> authorities)) {
            return List.of();
        }

        if (authorities.stream()
                .anyMatch(value -> !(value instanceof String))) {
            return List.of();
        }

        return authorities.stream()
                .map(String.class::cast)
                .filter(ALLOWED_AUTHORITIES::contains)
                .distinct()
                .<GrantedAuthority>map(SimpleGrantedAuthority::new)
                .toList();
    }
}
