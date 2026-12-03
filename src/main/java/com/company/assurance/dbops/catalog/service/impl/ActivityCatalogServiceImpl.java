package com.company.assurance.dbops.catalog.service.impl;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;

import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.company.assurance.dbops.catalog.data.request.MainActivityRequest;
import com.company.assurance.dbops.catalog.data.request.SubActivityRequest;
import com.company.assurance.dbops.catalog.data.response.MainActivityResponse;
import com.company.assurance.dbops.catalog.data.response.SubActivityResponse;
import com.company.assurance.dbops.catalog.entity.ActivityRiskClass;
import com.company.assurance.dbops.catalog.entity.MainActivity;
import com.company.assurance.dbops.catalog.entity.SubActivity;
import com.company.assurance.dbops.catalog.exception.ActivityCatalogConflictException;
import com.company.assurance.dbops.catalog.exception.ActivityCatalogNotFoundException;
import com.company.assurance.dbops.catalog.repository.ActivityCatalogRepository;
import com.company.assurance.dbops.catalog.service.ActivityCatalogService;
import com.company.assurance.dbops.common.api.CorrelationIdFilter;
import com.company.assurance.dbops.common.exception.BadRequestException;
import com.company.assurance.dbops.common.util.IdGenerator;
import com.company.assurance.dbops.security.CustomSecurityContextHolder;

@Service
public class ActivityCatalogServiceImpl implements ActivityCatalogService {
    private final ActivityCatalogRepository repository;
    private final CustomSecurityContextHolder security;
    private final Clock clock;

    public ActivityCatalogServiceImpl(ActivityCatalogRepository repository,
                                      CustomSecurityContextHolder security,
                                      Clock clock) {
        this.repository = repository;
        this.security = security;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public List<MainActivityResponse> listMain(boolean includeDisabled,
                                               int offset,
                                               int limit) {
        validatePage(offset, limit);
        return repository.listMain(includeDisabled, offset, limit)
                .stream()
                .map(MainActivityResponse::from)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<SubActivityResponse> listSub(String mainActivityId,
                                             boolean includeDisabled,
                                             int offset,
                                             int limit) {
        validatePage(offset, limit);
        MainActivity parent = repository.findMain(mainActivityId)
                .orElseThrow(ActivityCatalogNotFoundException::new);
        if (!includeDisabled && !parent.enabled()) {
            throw new ActivityCatalogNotFoundException();
        }
        return repository.listSub(mainActivityId, includeDisabled, offset, limit)
                .stream()
                .map(SubActivityResponse::from)
                .toList();
    }

    @Override
    @Transactional
    public MainActivityResponse createMain(MainActivityRequest request) {
        Instant now = now();
        String mainActivityId = IdGenerator.generate();
        var value = new MainActivity(mainActivityId,
                                     normalize(request.code()),
                                     request.name()
                                             .strip(),
                                     description(request.description()),
                                     request.riskClass(),
                                     request.enabled(),
                                     now,
                                     now);
        repository.insertMain(value);
        audit("MAIN_ACTIVITY_CREATED", null, value.enabled(), value.id(), null, value.riskClass(), now);
        return MainActivityResponse.from(value);
    }

    @Override
    @Transactional
    public MainActivityResponse updateMain(String id,
                                           MainActivityRequest request) {
        var old = repository.lockMain(id)
                .orElseThrow(ActivityCatalogNotFoundException::new);
        requireSameCode(old.code(), request.code());
        Instant now = now();
        var value = new MainActivity(old.id(),
                                     old.code(),
                                     request.name()
                                             .strip(),
                                     description(request.description()),
                                     request.riskClass(),
                                     request.enabled(),
                                     old.createdAt(),
                                     now);
        repository.updateMain(value);
        audit("MAIN_ACTIVITY_UPDATED", state(old.enabled()), value.enabled(), value.id(), old.riskClass(), value.riskClass(), now);
        return MainActivityResponse.from(value);
    }

    @Override
    @Transactional
    public SubActivityResponse createSub(String mainActivityId,
                                         SubActivityRequest request) {
        repository.lockMain(mainActivityId)
                .orElseThrow(ActivityCatalogNotFoundException::new);
        Instant now = now();
        var subActivityId = IdGenerator.generate();
        var value = new SubActivity(subActivityId,
                                    mainActivityId,
                                    normalize(request.code()),
                                    request.name()
                                            .strip(),
                                    description(request.description()),
                                    request.riskClass(),
                                    request.enabled(),
                                    now,
                                    now);
        repository.insertSub(value);
        audit("SUB_ACTIVITY_CREATED", null, value.enabled(), value.id(), null, value.riskClass(), now);
        return SubActivityResponse.from(value);
    }

    @Override
    @Transactional
    public SubActivityResponse updateSub(String mainActivityId,
                                         String subActivityId,
                                         SubActivityRequest request) {
        repository.lockMain(mainActivityId)
                .orElseThrow(ActivityCatalogNotFoundException::new);
        var old = repository.lockSub(mainActivityId, subActivityId)
                .orElseThrow(ActivityCatalogNotFoundException::new);
        requireSameCode(old.code(), request.code());
        Instant now = now();
        var value = new SubActivity(old.id(),
                                    old.mainActivityId(),
                                    old.code(),
                                    request.name()
                                            .strip(),
                                    description(request.description()),
                                    request.riskClass(),
                                    request.enabled(),
                                    old.createdAt(),
                                    now);
        repository.updateSub(value);
        audit("SUB_ACTIVITY_UPDATED", state(old.enabled()), value.enabled(), value.id(), old.riskClass(), value.riskClass(), now);
        return SubActivityResponse.from(value);
    }

    private void audit(String event,
                       String previous,
                       boolean enabled,
                       String id,
                       ActivityRiskClass previousRisk,
                       ActivityRiskClass newRisk,
                       Instant now) {
        repository.audit(security.currentUser(),
                         event,
                         MDC.get(CorrelationIdFilter.MDC_KEY),
                         previous,
                         state(enabled),
                         id,
                         previousRisk == null
                                 ? null
                                 : previousRisk.name(),
                         newRisk.name(),
                         now);
    }

    private static String state(boolean enabled) {
        return enabled
                ? "ENABLED"
                : "DISABLED";
    }

    private Instant now() {
        return clock.instant()
                .truncatedTo(ChronoUnit.MICROS);
    }

    private static String normalize(String code) {
        return code.toUpperCase(Locale.ROOT);
    }

    private static String description(String value) {
        return value == null || value.isBlank()
                ? null
                : value.strip();
    }

    private static void requireSameCode(String oldCode,
                                        String newCode) {
        if (!oldCode.equals(normalize(newCode))) {
            throw new ActivityCatalogConflictException();
        }
    }

    private static void validatePage(int offset,
                                     int limit) {
        if (offset < 0 || offset > 10000 || limit < 1 || limit > 100) {
            throw new BadRequestException("INVALID_CATALOG_PAGE",
                                          "Offset must be 0 to 10000 and limit must be 1 to 100");
        }
    }
}
