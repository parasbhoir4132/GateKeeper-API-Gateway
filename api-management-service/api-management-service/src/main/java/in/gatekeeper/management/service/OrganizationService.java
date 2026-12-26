package in.gatekeeper.management.service;

import in.gatekeeper.management.dto.RequestDto.OrganizationRequest;
import in.gatekeeper.management.dto.RequestDto.OrganizationStatusRequest;
import in.gatekeeper.management.dto.RequestDto.TenantAdminRequest;
import in.gatekeeper.management.dto.RequestDto.TenantOrganizationRequest;
import in.gatekeeper.management.dto.ResponseDto.OrganizationResponse;
import in.gatekeeper.management.dto.ResponseDto.TenantAdminResponse;
import in.gatekeeper.management.entity.ManagementUser;
import in.gatekeeper.management.entity.Organization;
import in.gatekeeper.management.entity.OrganizationStatus;
import in.gatekeeper.management.entity.Role;
import in.gatekeeper.management.event.GatewayConfigurationEventService;
import in.gatekeeper.management.exception.ApiException;
import in.gatekeeper.management.repository.ManagementUserRepository;
import in.gatekeeper.management.repository.OrganizationRepository;
import in.gatekeeper.management.repository.RoleRepository;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Service
public class OrganizationService {

    private final OrganizationRepository organizationRepository;
    private final ManagementUserRepository managementUserRepository;
    private final PasswordEncoder passwordEncoder;
    private final RoleRepository roleRepository;
    private final TenantContext tenantContext;
    private final AuditService auditService;
    private final GatewayConfigurationEventService configurationEventService;

    public OrganizationService(OrganizationRepository organizationRepository ,
                               ManagementUserRepository managementUserRepository,
                               PasswordEncoder passwordEncoder,
                               RoleRepository roleRepository,
                               TenantContext tenantContext,
                               AuditService auditService,
                               GatewayConfigurationEventService configurationEventService
                               ){
        this.organizationRepository = organizationRepository;
        this.managementUserRepository=managementUserRepository;
        this.passwordEncoder=passwordEncoder;
        this.roleRepository=roleRepository;
        this.tenantContext=tenantContext;
        this.auditService=auditService;
        this.configurationEventService=configurationEventService;
    }

    @Transactional
    public OrganizationResponse create(OrganizationRequest request){
        long startedAt = System.nanoTime();

        checkUnique(request.getName(), request.getSlug(), null);

        Organization organization = new Organization();
        organization.setName(request.getName());
        organization.setSlug(request.getSlug());
        organization.setStatus(OrganizationStatus.PENDING);
        organization.setCreatedAt(LocalDateTime.now());
        organization.setUpdatedAt(LocalDateTime.now());

        Organization saved = organizationRepository.save(organization); // ID generated here

        auditService.record(saved, "CREATE_ORGANIZATION", "ORGANIZATION",
                saved.getId().toString(), startedAt,
                "Organization created in PENDING status");

        return OrganizationResponse.from(saved);
    }

    @Transactional(readOnly = true)
    public List<OrganizationResponse> findAll(){
        List<OrganizationResponse> response = new ArrayList<>();

        for(Organization organization :
            organizationRepository.findAllByStatusNot(OrganizationStatus.DELETED)){
            response.add(OrganizationResponse.from(organization));
        }
        return response;
    }

    @Transactional(readOnly = true)
    public OrganizationResponse findById(Long id){
        return OrganizationResponse.from(getOrganization(id));
    }


    @Transactional
    public OrganizationResponse update(Long id , OrganizationRequest request){
        long startedAt= System.nanoTime();
        Organization organization = getOrganization(id);

        checkUnique(request.getName() , request.getSlug() , id);

        organization.setName(request.getName());
        organization.setSlug(request.getSlug());
        organization.setUpdatedAt(LocalDateTime.now());

        auditService.record(organization, "UPDATE_ORGANIZATION",
                "ORGANIZATION", id.toString(), startedAt,
                "Organization name and slug updated");

        configurationEventService.publish("ORGANIZATION UPDATED",organization.getId(),
                null ,null);

        return OrganizationResponse.from(organization);
    }

    @Transactional
    public OrganizationResponse changeStatus(Long id , OrganizationStatusRequest request){
        long startedAt = System.nanoTime();

        Organization organization = getOrganization(id);

        if(request.getStatus() == OrganizationStatus.DELETED){
            throw new ApiException(HttpStatus.BAD_REQUEST, "Use Delete to soft-delete an organization");
        }

        organization.setStatus(request.getStatus());
        organization.setUpdatedAt(LocalDateTime.now());

        auditService.record(organization, "CHANGE_ORGANIZATION_STATUS",
                "ORGANIZATION", id.toString(),
                startedAt, "Status changed to " + request.getStatus());

        configurationEventService.publish("ORGANIZARION_ " + request.getStatus(),
                organization.getId(),null ,null);

        return OrganizationResponse.from(organization);
    }

    @Transactional
    public void delete(Long id){
        long startedAt = System.nanoTime();

        Organization organization = getOrganization(id);
        organization.setStatus(OrganizationStatus.DELETED);
        organization.setDeletedAt(LocalDateTime.now());
        organization.setUpdatedAt(LocalDateTime.now());


        auditService.record(organization, "DELETE_ORGANIZATION",
                "ORGANIZATION", id.toString(), startedAt,
                "Organization soft-deleted");

        configurationEventService.publish("ORGANIZATION_DELETED", organization.getId(),
                null , null);
    }

    @Transactional
    public TenantAdminResponse createTenantAdmin(Long organizationId, TenantAdminRequest request) {
        long startedAt = System.nanoTime();
        Organization organization = getOrganization(organizationId);

        if(managementUserRepository.findByOrganizationId(organizationId).isPresent()) {
            throw new ApiException(HttpStatus.CONFLICT,
                    "This organization already has a tenant administrator");
        }

        if(managementUserRepository.existsByUsername(request.getUsername())) {
            throw new ApiException(HttpStatus.CONFLICT, "Username already exists");
        }

        Role role = roleRepository.findByName("TENANT_ADMIN")
                .orElseThrow(() -> new ApiException(HttpStatus.INTERNAL_SERVER_ERROR,
                        "TENANT_ADMIN role is missing"));

        ManagementUser user = new ManagementUser();
        user.setOrganization(organization);
        user.setRole(role);
        user.setUsername(request.getUsername());
        user.setPasswordHash(passwordEncoder.encode(request.getPassword()));
        user.setEnabled(request.isEnabled());
        user.setCreatedAt(LocalDateTime.now());
        user.setUpdatedAt(LocalDateTime.now());
        managementUserRepository.save(user);

        auditService.record(organization, "CREATE_TENANT_ADMIN",
                "MANAGEMENT_USER", user.getId().toString(),
                startedAt, "Tenant administrator created");

        return TenantAdminResponse.from(user);
    }

    @Transactional(readOnly = true)
    public TenantAdminResponse getTenantAdmin(Long organizationId){
        return TenantAdminResponse.from(getTenantAdminEntity(organizationId));
    }

    @Transactional
    public TenantAdminResponse updateTenantAdmin(Long organizationId, TenantAdminRequest request) {
        long startedAt = System.nanoTime();
        ManagementUser user = getTenantAdminEntity(organizationId);

        if(!user.getUsername().equals(request.getUsername())
                && managementUserRepository.existsByUsername(request.getUsername())) {
            throw new ApiException(HttpStatus.CONFLICT, "Username already exists");
        }

        user.setUsername(request.getUsername());
        user.setPasswordHash(passwordEncoder.encode(request.getPassword()));
        user.setEnabled(request.isEnabled());
        user.setUpdatedAt(LocalDateTime.now());

        auditService.record(user.getOrganization(), "UPDATE_TENANT_ADMIN",
                "MANAGEMENT_USER", user.getId().toString(), startedAt,
                "Tenant administrator updated");

        return TenantAdminResponse.from(user);
    }

    @Transactional
    public void deleteTenantAdmin(Long organizationId) {
        long startedAt = System.nanoTime();

        ManagementUser user = getTenantAdminEntity(organizationId);

        auditService.record(user.getOrganization(), "DELETE_TENANT_ADMIN",
                "MANAGEMENT_USER", user.getId().toString(), startedAt,
                "Tenant administrator deleted");

        managementUserRepository.delete(user);
    }




    private ManagementUser getTenantAdminEntity(Long organizationId){
        getOrganization(organizationId);
        return managementUserRepository.findByOrganizationId(organizationId)
                .orElseThrow(()-> new ApiException(HttpStatus.NOT_FOUND, "Tenant Administrator not found"));
    }

    private Organization getOrganization(Long id ){
        return organizationRepository.findByIdAndStatusNot( id , OrganizationStatus.DELETED)
                .orElseThrow( ()-> new ApiException(HttpStatus.NOT_FOUND , "Organization not found"));
    }

    private void checkUnique(String name, String slug, Long currentId) {
        if (organizationRepository.existsByNameIgnoreCase(name)) {
            Organization current = currentId == null ?
                    null : organizationRepository.findById(currentId).orElse(null);

            if (current == null || !current.getName().equalsIgnoreCase(name)) {
                throw new ApiException(HttpStatus.CONFLICT, "Organization name already exists");
            }
        }

        if (organizationRepository.existsBySlugIgnoreCase(slug)) {
            Organization current = currentId == null ?
                    null : organizationRepository.findById(currentId).orElse(null);

            if (current == null || !current.getSlug().equalsIgnoreCase(slug)) {
                throw new ApiException(HttpStatus.CONFLICT, "Organization slug already exists");
            }
        }
    }


    // methods for tenant admin

    @Transactional(readOnly = true)
    public OrganizationResponse getOwnOrganization(){
        return OrganizationResponse.from(tenantContext.getOrganization());
    }


    @Transactional
    public OrganizationResponse updateOwnOrganization(TenantOrganizationRequest tenantOrganizationRequest){

        long startedAt = System.nanoTime();

        Organization organization = tenantContext.getOrganization();

        if(!organization.getName().equalsIgnoreCase(tenantOrganizationRequest.getName())
        && organizationRepository.existsByNameIgnoreCase(tenantOrganizationRequest.getName())){
            throw new ApiException(HttpStatus.CONFLICT,"Organization name already exists");
        }

        organization.setName(tenantOrganizationRequest.getName());
        organization.setUpdatedAt(LocalDateTime.now());

        auditService.record(organization, "UPDATE_OWN_ORGANIZATION",
                "ORGANIZATION", organization.getId().toString(), startedAt,
                "Tenant updated its organization name");

        return OrganizationResponse.from(organization);
    }



}
