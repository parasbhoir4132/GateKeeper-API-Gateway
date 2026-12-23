package in.gatekeeper.management.repository;

import in.gatekeeper.management.entity.ApiRoute;
import in.gatekeeper.management.entity.OrganizationStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ApiRouteRepository extends JpaRepository<ApiRoute , Long> {

    Optional<ApiRoute> findByIdAndOrganizationId(Long id, Long organizationId);

    List<ApiRoute> findAllByActiveTrueAndOrganizationStatus(OrganizationStatus status);

    List<ApiRoute> findAllByOrganizationId(Long organizationId);

    boolean existsByOrganizationIdAndRouteId(Long organizationId, String routeId);

}
