package in.gatekeeper.management.service;

import in.gatekeeper.management.dto.RequestDto.HeaderRuleRequest;
import in.gatekeeper.management.dto.RequestDto.RouteRequest;
import in.gatekeeper.management.dto.RequestDto.RouteStatusRequest;
import in.gatekeeper.management.dto.ResponseDto.AuditRecordResponse;
import in.gatekeeper.management.dto.ResponseDto.RouteResponse;
import in.gatekeeper.management.dto.ResponseDto.RouteVersionResponse;
import in.gatekeeper.management.entity.*;
import in.gatekeeper.management.event.GatewayConfigurationEventService;
import in.gatekeeper.management.exception.ApiException;
import in.gatekeeper.management.repository.ApiRouteRepository;
import in.gatekeeper.management.repository.ControlPlaneAuditRecordRepository;
import in.gatekeeper.management.repository.RouteConfigurationVersionRepository;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.time.LocalDateTime;
import java.util.*;

@Service
public class RouteService {

    private final ApiRouteRepository apiRouteRepository;
    private final TenantContext tenantContext;
    private final ObjectMapper objectMapper;
    private final RouteConfigurationVersionRepository routeConfigurationVersionRepository;
    private final AuditService auditService;
    private final ControlPlaneAuditRecordRepository controlPlaneAuditRecordRepository;
    private final GatewayConfigurationEventService configurationEventService;


    public RouteService(ApiRouteRepository apiRouteRepository,
                        TenantContext tenantContext,
                        ObjectMapper objectMapper,
                        RouteConfigurationVersionRepository routeConfigurationVersionRepository,
                        AuditService auditService,
                        ControlPlaneAuditRecordRepository controlPlaneAuditRecordRepository,
                        GatewayConfigurationEventService configurationEventService
                        ){
        this.apiRouteRepository=apiRouteRepository;
        this.tenantContext=tenantContext;
        this.objectMapper=objectMapper;
        this.routeConfigurationVersionRepository=routeConfigurationVersionRepository;
        this.auditService=auditService;
        this.controlPlaneAuditRecordRepository=controlPlaneAuditRecordRepository;
        this.configurationEventService=configurationEventService;
    }


    @Transactional
    public RouteResponse create(RouteRequest routeRequest){

        long startedAt = System.nanoTime();

        Organization organization = tenantContext.getOrganization();

        validate(routeRequest, organization);

        if (apiRouteRepository.existsByOrganizationIdAndRouteId(organization.getId(), routeRequest.getRouteId())){
            throw new ApiException(HttpStatus.CONFLICT,"Route ID already exists for this organization");
        }

        ApiRoute route = new ApiRoute();
        route.setOrganization(organization);
        route.setConfigurationVersion(1L);
        route.setCreatedAt(LocalDateTime.now());


        apply(route, routeRequest);
        apiRouteRepository.save(route);

        saveVersion(route, "CREATED");

        auditService.record(organization, "CREATE_ROUTE",
                "API_ROUTE", route.getRouteId(), startedAt,
                "Route configuration version 1 created");

        configurationEventService.publish("CREATE", organization.getId(),
                route.getRouteId(),route.getConfigurationVersion());

        return RouteResponse.from(route);

    }

    @Transactional(readOnly = true)
    public List<RouteResponse> findAllForTenant() {
        Organization organization = tenantContext.getOrganization();
        return toResponses(apiRouteRepository.findAllByOrganizationId(organization.getId()));
    }

    @Transactional(readOnly = true)
    public RouteResponse findById(Long id){
        Organization organization = tenantContext.getOrganization();
        return RouteResponse.from(getOwnedRoute(id , organization.getId()));
    }

    @Transactional
    public RouteResponse update(Long id , RouteRequest routeRequest){
        long startedAt = System.nanoTime();

        Organization organization = tenantContext.getOrganization();
        ApiRoute route = getOwnedRoute(id , organization.getId());

        if (!route.getRouteId().equals(routeRequest.getRouteId())){
            throw new ApiException(HttpStatus.BAD_REQUEST,"Route ID doesn't changes");
        }

        validate(routeRequest,organization);

        route.setConfigurationVersion(route.getConfigurationVersion()+ 1);

        apply(route, routeRequest);

        saveVersion(route , "UPDATED");

        auditService.record(organization, "UPDATE_ROUTE", "API_ROUTE",
                route.getRouteId(), startedAt, "Route configuration version " +
                        route.getConfigurationVersion() + " created");

        configurationEventService.publish("UPDATED", organization.getId(),
                route.getRouteId(),route.getConfigurationVersion());

        return  RouteResponse.from(route);
    }

    @Transactional
    public RouteResponse changeStatus(Long id , RouteStatusRequest routeStatusRequest){
        long startedAt = System.nanoTime();

        Organization organization = tenantContext.getOrganization();
        ApiRoute route = getOwnedRoute(id , organization.getId());
        route.setActive(routeStatusRequest.getActive());
        route.setConfigurationVersion(route.getConfigurationVersion() + 1);
        route.setUpdatedAt(LocalDateTime.now());

        String changeType = routeStatusRequest.getActive() ? "ACTIVATED" : "DEACTIVATED";
        String action = routeStatusRequest.getActive() ? "ACTIVATE_ROUTE" : "DEACTIVATE_ROUTE";

        saveVersion(route , changeType);

        auditService.record(organization, action, "API_ROUTE", route.getRouteId(), startedAt,
                "Route configuration version " + route.getConfigurationVersion() + " created");

        configurationEventService.publish(changeType,organization.getId(),
                route.getRouteId(), route.getConfigurationVersion());

        return RouteResponse.from(route);
    }

    @Transactional
    public void delete(Long id){
        long startedAt = System.nanoTime();

        Organization organization = tenantContext.getOrganization();
        ApiRoute route = getOwnedRoute(id , organization.getId());

        route.setConfigurationVersion(route.getConfigurationVersion() + 1);
        route.setUpdatedAt(LocalDateTime.now());

        saveVersion(route ,"DELETED");

        auditService.record(organization, "DELETE_ROUTE", "API_ROUTE", route.getRouteId(), startedAt,
                "Final configuration saved as version " + route.getConfigurationVersion());

        configurationEventService.publish("DELETED",organization.getId(),
                route.getRouteId(),route.getConfigurationVersion());

        apiRouteRepository.delete(route);

    }

    public void validate(RouteRequest routeRequest , Organization organization){
        String tenantPrefix = "/" + organization.getSlug() + "/";

        if(!routeRequest.getPathPattern().startsWith(tenantPrefix)){
            throw new ApiException(HttpStatus.BAD_REQUEST, "PathPattern must start with tenantPrefix" + tenantPrefix);
        }

        if (!routeRequest.getTargetPathPrefix().startsWith("/")){
            throw new ApiException(HttpStatus.BAD_REQUEST ,"TargetPathPrefix must start with /");
        }

        try {
            URI uri = URI.create(routeRequest.getTargetBaseUrl());
            if (!"http".equalsIgnoreCase(uri.getScheme()) && !"https".equalsIgnoreCase(uri.getScheme())){
                throw new IllegalArgumentException();
            }
        }
        catch (IllegalArgumentException e){
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "targetBaseUrl must be a valid HTTP or HTTPS URL");
        }

        normalizeMethods(routeRequest.getAllowedMethods());

        for(HeaderRuleRequest rule : routeRequest.getHeaderRules()) {
            String direction = rule.getDirection().toUpperCase(Locale.ENGLISH);
            String action = rule.getAction().toUpperCase(Locale.ENGLISH);
            if(!"REQUEST".equals(direction) && !"RESPONSE".equals(direction)) {
                throw new ApiException(HttpStatus.BAD_REQUEST,
                        "Header direction must be REQUEST or RESPONSE");
            }
            if(!"ADD".equals(action) && !"REMOVE".equals(action)) {
                throw new ApiException(HttpStatus.BAD_REQUEST,
                        "Header action must be ADD or REMOVE");
            }
            if("ADD".equals(action) &&
                    (rule.getHeaderValue() == null || rule.getHeaderValue().trim().isEmpty())) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "ADD header rules require headerValue");
            }
        }

    }

    public Set<String> normalizeMethods(Set<String> methods){
        Set<String> normalized = new HashSet<>();

        for (String method : methods){
            String value = method.toUpperCase(Locale.ENGLISH);
            try {
                HttpMethod.valueOf(value);
            }catch (IllegalArgumentException exception){
                throw  new ApiException(HttpStatus.BAD_REQUEST,"Unsupported HTTP Method" + method);
            }
            normalized.add(value);
        }
        return normalized;
    }


    private ApiRoute getOwnedRoute(Long id, Long organizationId) {
        return apiRouteRepository.findByIdAndOrganizationId(id, organizationId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Route not found"));
    }

    private void apply(ApiRoute route, RouteRequest request) {
        route.setRouteId(request.getRouteId());
        route.setName(request.getName());
        route.setPathPattern(request.getPathPattern());
        route.setTargetBaseUrl(request.getTargetBaseUrl());
        route.setTargetPathPrefix(request.getTargetPathPrefix());
        route.setRequestsPerMinute(request.getRequestsPerMinute());
        route.setResponseTimeoutMs(request.getResponseTimeoutMs());
        route.setIdempotencyEnabled(request.isIdempotencyEnabled());
        route.setActive(request.isActive());
        route.setUpdatedAt(LocalDateTime.now());
        route.setAllowedMethods(normalizeMethods(request.getAllowedMethods()));

        route.getHeaderRules().clear();
        for(HeaderRuleRequest ruleRequest : request.getHeaderRules()) {
            RouteHeaderRule rule = new RouteHeaderRule();
            rule.setRoute(route);
            rule.setDirection(ruleRequest.getDirection().toUpperCase(Locale.ENGLISH));
            rule.setAction(ruleRequest.getAction().toUpperCase(Locale.ENGLISH));
            rule.setHeaderName(ruleRequest.getHeaderName());
            rule.setHeaderValue(ruleRequest.getHeaderValue());
            rule.setCreatedAt(LocalDateTime.now());
            rule.setUpdatedAt(LocalDateTime.now());
            route.getHeaderRules().add(rule);
        }
    }

    private List<RouteResponse> toResponses(List<ApiRoute> routes) {
        List<RouteResponse> response = new ArrayList<RouteResponse>();
        for(ApiRoute route : routes) {
            response.add(RouteResponse.from(route));
        }
        return response;
    }

    //GAETWAY METHODS

    @Transactional(readOnly = true)
    public List<RouteResponse> findAllActiveForGateway(){
        return toResponses(
                apiRouteRepository.findAllByActiveTrueAndOrganizationStatus(OrganizationStatus.ACTIVE)
        );
    }

    private void saveVersion(ApiRoute route, String changeType){

        RouteConfigurationVersion version = new RouteConfigurationVersion();
        version.setOrganization(route.getOrganization());
        version.setRouteId(route.getRouteId());
        version.setVersionNumber(route.getConfigurationVersion());
        version.setChangeType(changeType);
        version.setConfigurationSnapshot(objectMapper.writeValueAsString(RouteResponse.from(route)));
        version.setCreatedAt(LocalDateTime.now());

        routeConfigurationVersionRepository.save(version);

    }

    @Transactional(readOnly = true)
    public List<RouteVersionResponse>getVersions (String routeId){
        Organization organization = tenantContext.getOrganization();

        List<RouteVersionResponse> response = new ArrayList<>();

        List<RouteConfigurationVersion> versions = routeConfigurationVersionRepository.findAllByOrganizationIdAndRouteIdOrderByVersionNumberDesc(
                organization.getId() , routeId
        );

        for (RouteConfigurationVersion version : versions){
            response.add(RouteVersionResponse.from(version));
        }

        return response;

    }

    @Transactional(readOnly = true)
    public List<AuditRecordResponse> getAuditRecords() {
        Organization organization = tenantContext.getOrganization();

        List<AuditRecordResponse> response = new ArrayList<AuditRecordResponse>();

        List<ControlPlaneAuditRecord> records =controlPlaneAuditRecordRepository
                .findAllByOrganizationIdOrderByCreatedAtDesc(organization.getId());

        for(ControlPlaneAuditRecord record : records) {
            response.add(AuditRecordResponse.from(record));
        }
        return response;
    }

}
