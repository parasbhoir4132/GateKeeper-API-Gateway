package in.gatekeeper.management.service;

import in.gatekeeper.management.dto.RequestDto.HeaderRuleRequest;
import in.gatekeeper.management.dto.RequestDto.RouteRequest;
import in.gatekeeper.management.dto.RequestDto.RouteStatusRequest;
import in.gatekeeper.management.dto.ResponseDto.RouteResponse;
import in.gatekeeper.management.entity.ApiRoute;
import in.gatekeeper.management.entity.Organization;
import in.gatekeeper.management.entity.OrganizationStatus;
import in.gatekeeper.management.entity.RouteHeaderRule;
import in.gatekeeper.management.exception.ApiException;
import in.gatekeeper.management.repository.ApiRouteRepository;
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

    public RouteService(ApiRouteRepository apiRouteRepository,
                        TenantContext tenantContext,
                        ObjectMapper objectMapper
                        ){
        this.apiRouteRepository=apiRouteRepository;
        this.tenantContext=tenantContext;
        this.objectMapper=objectMapper;
    }


    @Transactional
    public RouteResponse create(RouteRequest routeRequest){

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

        return RouteResponse.from(route);
    }

    @Transactional
    public void delete(Long id){
        long startedAt = System.nanoTime();

        Organization organization = tenantContext.getOrganization();
        ApiRoute route = getOwnedRoute(id , organization.getId());

        route.setConfigurationVersion(route.getConfigurationVersion() + 1);
        route.setUpdatedAt(LocalDateTime.now());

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


}
