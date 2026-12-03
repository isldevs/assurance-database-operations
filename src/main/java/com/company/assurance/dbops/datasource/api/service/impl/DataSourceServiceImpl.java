package com.company.assurance.dbops.datasource.api.service.impl;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.company.assurance.dbops.datasource.api.data.request.DataSourceRequest;
import com.company.assurance.dbops.datasource.api.data.response.DataSourceResponse;
import com.company.assurance.dbops.datasource.api.entity.DataSource;
import com.company.assurance.dbops.datasource.api.exception.DataSourceNotFoundException;
import com.company.assurance.dbops.datasource.api.repository.DataSourceRepository;
import com.company.assurance.dbops.datasource.api.service.DataSourceService;
import com.company.assurance.dbops.security.CustomSecurityContextHolder;

@Service
public class DataSourceServiceImpl implements DataSourceService {

    private final DataSourceRepository repository;
    private final CustomSecurityContextHolder securityContextHolder;
    private final Clock clock;

    public DataSourceServiceImpl(DataSourceRepository repository,
                                 CustomSecurityContextHolder securityContextHolder,
                                 Clock clock) {
        this.repository = repository;
        this.securityContextHolder = securityContextHolder;
        this.clock = clock;
    }

    @Override
    @Transactional
    public DataSourceResponse create(DataSourceRequest request) {

        String userId = securityContextHolder.currentUser();
        String code = normalizeCode(request.dataSourceCode());

        Instant now = clock.instant();

        DataSource definition = new DataSource(UUID.randomUUID()
                .toString(),
                                               code,
                                               request.dataSourceName()
                                                       .strip(),
                                               request.engine(),
                                               blankToNull(request.description()),
                                               request.enabledOrDefault(),
                                               userId,
                                               now,
                                               now);

        repository.insert(definition);

        return toResponse(definition);
    }

    @Override
    @Transactional(readOnly = true)
    public List<DataSourceResponse> list() {

        return repository.findAll()
                .stream()
                .map(DataSourceServiceImpl::toResponse)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public DataSourceResponse get(String id) {

        return repository.findById(id)
                .map(DataSourceServiceImpl::toResponse)
                .orElseThrow(() -> new DataSourceNotFoundException(id));
    }

    private static DataSourceResponse toResponse(DataSource definition) {

        return new DataSourceResponse(definition.id(),
                                      definition.dataSourceCode(),
                                      definition.dataSourceName(),
                                      definition.engine(),
                                      definition.description(),
                                      definition.enabled(),
                                      definition.createdBy());
    }

    private static String normalizeCode(String value) {

        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("dataSourceCode is required");
        }

        return value.strip()
                .toUpperCase(Locale.ROOT);
    }

    private static String blankToNull(String value) {

        if (value == null || value.isBlank()) {
            return null;
        }

        return value.strip();
    }
}
