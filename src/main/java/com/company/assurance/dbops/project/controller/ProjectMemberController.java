package com.company.assurance.dbops.project.controller;

import java.util.List;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.company.assurance.dbops.common.api.ApiResponse;
import com.company.assurance.dbops.common.api.CorrelationIdFilter;
import com.company.assurance.dbops.project.data.request.ProjectMemberRequest;
import com.company.assurance.dbops.project.data.request.ProjectMemberRoleRequest;
import com.company.assurance.dbops.project.data.request.ProjectMemberStatusRequest;
import com.company.assurance.dbops.project.data.response.ProjectMemberResponse;
import com.company.assurance.dbops.project.service.ProjectMemberService;

@RestController
@RequestMapping("/api/v1/projects/{projectId}/members")
public class ProjectMemberController {

    private final ProjectMemberService memberService;

    public ProjectMemberController(ProjectMemberService memberService) {
        this.memberService = memberService;
    }

    @GetMapping
    public ApiResponse<List<ProjectMemberResponse>> listMembers(@PathVariable String projectId,
                                                                HttpServletRequest request) {

        return ApiResponse.ok(memberService.listMembers(projectId), correlationId(request));
    }

    @PostMapping
    public ResponseEntity<ApiResponse<ProjectMemberResponse>> addMember(@PathVariable String projectId,
                                                                        @Valid @RequestBody ProjectMemberRequest body,
                                                                        HttpServletRequest request) {

        ProjectMemberResponse result = memberService.addMember(projectId, body);

        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(result, correlationId(request)));
    }

    @PatchMapping("/{memberId}/role")
    public ApiResponse<ProjectMemberResponse> updateRole(@PathVariable String projectId,
                                                         @PathVariable String memberId,
                                                         @Valid @RequestBody ProjectMemberRoleRequest body,
                                                         HttpServletRequest request) {

        return ApiResponse.ok(memberService.updateRole(projectId, memberId, body), correlationId(request));
    }

    @PatchMapping("/{memberId}/status")
    public ApiResponse<ProjectMemberResponse> updateStatus(@PathVariable String projectId,
                                                           @PathVariable String memberId,
                                                           @Valid @RequestBody ProjectMemberStatusRequest body,
                                                           HttpServletRequest request) {

        return ApiResponse.ok(memberService.updateStatus(projectId, memberId, body), correlationId(request));
    }

    private static String correlationId(HttpServletRequest request) {
        Object value = request.getAttribute(CorrelationIdFilter.REQUEST_ATTRIBUTE);

        return value == null
                ? null
                : value.toString();
    }
}
