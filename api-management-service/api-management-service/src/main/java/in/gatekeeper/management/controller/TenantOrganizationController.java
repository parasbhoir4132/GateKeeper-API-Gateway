package in.gatekeeper.management.controller;

import in.gatekeeper.management.dto.RequestDto.OrganizationRequest;
import in.gatekeeper.management.dto.RequestDto.TenantOrganizationRequest;
import in.gatekeeper.management.dto.ResponseDto.OrganizationResponse;
import in.gatekeeper.management.service.OrganizationService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/tenant/organization")
public class TenantOrganizationController {

    private final OrganizationService organizationService;

    public TenantOrganizationController(OrganizationService organizationService){
        this.organizationService=organizationService;
    }

    @GetMapping
    public ResponseEntity<OrganizationResponse> getOwnOrganization(){
        return ResponseEntity.ok(organizationService.getOwnOrganization());
    }

    @PutMapping
    public ResponseEntity<OrganizationResponse> updateOwnOrganization(
            @Valid @RequestBody TenantOrganizationRequest tenantOrganizationRequest
            ){
        return ResponseEntity.ok(organizationService.updateOwnOrganization(tenantOrganizationRequest));

    }

}
