package Tenant.Owner.Management.TOM.Service;

import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import Tenant.Owner.Management.TOM.Constants.UserRole;
import Tenant.Owner.Management.TOM.DTO.LeaseResponse;
import Tenant.Owner.Management.TOM.DTO.TenantDetailsResponse;
import Tenant.Owner.Management.TOM.Entity.Lease;
import Tenant.Owner.Management.TOM.Entity.User;
import Tenant.Owner.Management.TOM.Repository.LeaseRepository;
import Tenant.Owner.Management.TOM.Repository.MaintenanceRequestRepository;
import Tenant.Owner.Management.TOM.Repository.UserRepository;

@Service
public class TenantDetailsService {
    private final UserRepository userRepository;
    private final LeaseRepository leaseRepository;
    private final MaintenanceRequestRepository maintenanceRequestRepository;

    public TenantDetailsService(
            UserRepository userRepository,
            LeaseRepository leaseRepository,
            MaintenanceRequestRepository maintenanceRequestRepository) {
        this.userRepository = userRepository;
        this.leaseRepository = leaseRepository;
        this.maintenanceRequestRepository = maintenanceRequestRepository;
    }

    @Transactional(readOnly = true)
    public TenantDetailsResponse getTenantDetails(Long tenantId, Long ownerId) {
        List<Lease> leases = leaseRepository.findOwnerTenantLeasesWithDetails(tenantId, ownerId);
        if (leases.isEmpty()) {
            throw new NoSuchElementException("Tenant not found for this owner");
        }

        User tenant = userRepository.findById(tenantId)
                .filter(user -> user.hasRole(UserRole.TENANT))
                .orElseThrow(() -> new NoSuchElementException("Tenant not found for this owner"));

        TenantDetailsResponse response = new TenantDetailsResponse();
        response.setId(tenant.getId());
        response.setName(tenant.getName());
        response.setEmail(tenant.getEmail());
        response.setPhone(tenant.getPhone());
        response.setTenantCode(tenant.getTenantCode());
        response.setCreatedAt(tenant.getCreatedAt());
        response.setMaintenanceRequestCount(
                maintenanceRequestRepository.countByTenantIdAndProperty_OwnerId(tenantId, ownerId));
        Map<Long, Long> countsByProperty = maintenanceRequestRepository
                .countByTenantAndOwnerGroupedByProperty(tenantId, ownerId)
                .stream()
                .collect(Collectors.toMap(
                        MaintenanceRequestRepository.PropertyMaintenanceCount::getPropertyId,
                        MaintenanceRequestRepository.PropertyMaintenanceCount::getRequestCount,
                        Long::sum));
        Map<Long, Long> maintenanceRequestsByProperty = new LinkedHashMap<>();
        leases.stream().map(lease -> lease.getProperty().getId()).distinct().forEach(propertyId ->
                maintenanceRequestsByProperty.put(propertyId,
                        countsByProperty.getOrDefault(propertyId, 0L)));
        response.setMaintenanceRequestsByProperty(maintenanceRequestsByProperty);
        User owner = userRepository.findById(ownerId)
                .orElseThrow(() -> new NoSuchElementException("Property owner not found"));
        response.setLeases(leases.stream().map(lease -> toLeaseResponse(lease, owner)).toList());
        return response;
    }

    private LeaseResponse toLeaseResponse(Lease lease, User owner) {
        LeaseResponse response = new LeaseResponse();
        response.setId(lease.getId());
        response.setPropertyId(lease.getProperty().getId());
        response.setPropertyTitle(lease.getProperty().getTitle());
        response.setAmenities(lease.getProperty().getAmenities().stream()
                .sorted(String.CASE_INSENSITIVE_ORDER).toList());
        response.setTenantId(lease.getTenant().getId());
        response.setTenantName(lease.getTenant().getName());
        response.setTenantCode(lease.getTenant().getTenantCode());
        response.setOwnerName(owner.getName());
        response.setOwnerEmail(owner.getEmail());
        response.setOwnerPhone(owner.getPhone());
        response.setStartDate(lease.getStartDate());
        response.setEndDate(lease.getEndDate());
        response.setMonthlyRent(lease.getMonthlyRent());
        response.setFineGraceDays(lease.getFineGraceDays());
        response.setFinePerDay(lease.getFinePerDay());
        response.setStatus(lease.getStatus() != null ? lease.getStatus().name() : null);
        return response;
    }
}
