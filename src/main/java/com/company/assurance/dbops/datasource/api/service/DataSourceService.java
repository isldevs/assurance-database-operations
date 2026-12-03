package com.company.assurance.dbops.datasource.api.service;

import java.util.List;

import org.springframework.security.access.prepost.PreAuthorize;

import com.company.assurance.dbops.datasource.api.data.request.DataSourceRequest;
import com.company.assurance.dbops.datasource.api.data.response.DataSourceResponse;

@PreAuthorize("isAuthenticated()")
public interface DataSourceService {

    @PreAuthorize("hasAuthority('DATASOURCE_CATALOG_MANAGE')")
    DataSourceResponse create(DataSourceRequest request);

    List<DataSourceResponse> list();

    DataSourceResponse get(String id);
}
