package com.company.assurance.dbops.catalog.controller;

import java.util.List;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.company.assurance.dbops.catalog.data.request.MainActivityRequest;
import com.company.assurance.dbops.catalog.data.request.SubActivityRequest;
import com.company.assurance.dbops.catalog.data.response.MainActivityResponse;
import com.company.assurance.dbops.catalog.data.response.SubActivityResponse;
import com.company.assurance.dbops.catalog.service.ActivityCatalogService;
import com.company.assurance.dbops.common.api.ApiResponse;

@RestController
@RequestMapping("/api/v1/db/activity-catalog")
public class ActivityCatalogController {
    private final ActivityCatalogService service;

    public ActivityCatalogController(ActivityCatalogService service) {
        this.service = service;
    }

    @GetMapping
    ApiResponse<List<MainActivityResponse>> listMain(@RequestParam(defaultValue = "false") boolean includeDisabled,
                                                     @RequestParam(defaultValue = "0") int offset,
                                                     @RequestParam(defaultValue = "100") int limit) {
        return ApiResponse.ok(service.listMain(includeDisabled, offset, limit));
    }

    @PostMapping
    ResponseEntity<ApiResponse<MainActivityResponse>> createMain(@Valid @RequestBody MainActivityRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(service.createMain(request)));
    }

    @PutMapping("/{id}")
    ApiResponse<MainActivityResponse> updateMain(@PathVariable String id,
                                                 @Valid @RequestBody MainActivityRequest request) {
        return ApiResponse.ok(service.updateMain(id, request));
    }

    @GetMapping("/{id}/sub-activities")
    ApiResponse<List<SubActivityResponse>> listSub(@PathVariable String id,
                                                   @RequestParam(defaultValue = "false") boolean includeDisabled,
                                                   @RequestParam(defaultValue = "0") int offset,
                                                   @RequestParam(defaultValue = "100") int limit) {
        return ApiResponse.ok(service.listSub(id, includeDisabled, offset, limit));
    }

    @PostMapping("/{id}/sub-activities")
    ResponseEntity<ApiResponse<SubActivityResponse>> createSub(@PathVariable String id,
                                                               @Valid @RequestBody SubActivityRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(service.createSub(id, request)));
    }

    @PutMapping("/{id}/sub-activities/{subActivityId}")
    ApiResponse<SubActivityResponse> updateSub(@PathVariable String id,
                                               @PathVariable String subActivityId,
                                               @Valid @RequestBody SubActivityRequest request) {
        return ApiResponse.ok(service.updateSub(id, subActivityId, request));
    }
}
