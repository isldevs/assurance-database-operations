package com.company.assurance.dbops.catalog.service;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import org.springframework.security.access.prepost.PreAuthorize;

import com.company.assurance.dbops.catalog.data.request.MainActivityRequest;
import com.company.assurance.dbops.catalog.data.request.SubActivityRequest;
import com.company.assurance.dbops.catalog.data.response.MainActivityResponse;
import com.company.assurance.dbops.catalog.data.response.SubActivityResponse;

@PreAuthorize("isAuthenticated()")
public interface ActivityCatalogService {
    @PreAuthorize("isAuthenticated() and (!#includeDisabled or hasAuthority('ACTIVITY_CATALOG_MANAGE'))")
    List<MainActivityResponse> listMain(boolean includeDisabled,
                                        int offset,
                                        int limit);

    @PreAuthorize("isAuthenticated() and (!#includeDisabled or hasAuthority('ACTIVITY_CATALOG_MANAGE'))")
    List<SubActivityResponse> listSub(String mainActivityId,
                                      boolean includeDisabled,
                                      int offset,
                                      int limit);

    @PreAuthorize("hasAuthority('ACTIVITY_CATALOG_MANAGE')")
    MainActivityResponse createMain(@NotNull @Valid MainActivityRequest request);

    @PreAuthorize("hasAuthority('ACTIVITY_CATALOG_MANAGE')")
    MainActivityResponse updateMain(String id,
                                    @NotNull @Valid MainActivityRequest request);

    @PreAuthorize("hasAuthority('ACTIVITY_CATALOG_MANAGE')")
    SubActivityResponse createSub(String mainActivityId,
                                  @NotNull @Valid SubActivityRequest request);

    @PreAuthorize("hasAuthority('ACTIVITY_CATALOG_MANAGE')")
    SubActivityResponse updateSub(String mainActivityId,
                                  String subActivityId,
                                  @NotNull @Valid SubActivityRequest request);
}
