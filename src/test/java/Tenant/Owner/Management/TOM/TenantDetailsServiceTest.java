package Tenant.Owner.Management.TOM;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import Tenant.Owner.Management.TOM.Constants.LeaseStatus;
import Tenant.Owner.Management.TOM.Constants.UserRole;
import Tenant.Owner.Management.TOM.Entity.Lease;
import Tenant.Owner.Management.TOM.Entity.Property;
import Tenant.Owner.Management.TOM.Entity.User;
import Tenant.Owner.Management.TOM.Repository.LeaseRepository;
import Tenant.Owner.Management.TOM.Repository.MaintenanceRequestRepository;
import Tenant.Owner.Management.TOM.Repository.UserRepository;
import Tenant.Owner.Management.TOM.Service.TenantDetailsService;

@ExtendWith(MockitoExtension.class)
class TenantDetailsServiceTest {

    @Mock
    private UserRepository userRepository;
    @Mock
    private LeaseRepository leaseRepository;
    @Mock
    private MaintenanceRequestRepository maintenanceRequestRepository;

    @InjectMocks
    private TenantDetailsService tenantDetailsService;

    @Test
    void usesSingleGroupedCountQueryAndPreservesZeroCountsForLeasedProperties() {
        User owner = user(1L, UserRole.OWNER, "Owner", "owner@example.test");
        User tenant = user(7L, UserRole.TENANT, "Tenant", "tenant@example.test");
        tenant.setTenantCode("TNT-ABC");

        Lease leaseA = lease(10L, property(100L, 1L, "Alpha Flat"), tenant, LocalDate.of(2026, 2, 1));
        Lease leaseB = lease(11L, property(200L, 1L, "Beta Flat"), tenant, LocalDate.of(2026, 1, 1));

        when(leaseRepository.findOwnerTenantLeasesWithDetails(7L, 1L)).thenReturn(List.of(leaseA, leaseB));
        when(userRepository.findById(7L)).thenReturn(Optional.of(tenant));
        when(userRepository.findById(1L)).thenReturn(Optional.of(owner));
        when(maintenanceRequestRepository.countByTenantIdAndProperty_OwnerId(7L, 1L)).thenReturn(3L);
        when(maintenanceRequestRepository.countByTenantAndOwnerGroupedByProperty(7L, 1L))
                .thenReturn(List.of(countRow(100L, 3L)));

        var details = tenantDetailsService.getTenantDetails(7L, 1L);

        assertEquals(3L, details.getMaintenanceRequestCount());
        assertEquals(2, details.getMaintenanceRequestsByProperty().size());
        assertEquals(3L, details.getMaintenanceRequestsByProperty().get(100L));
        assertEquals(0L, details.getMaintenanceRequestsByProperty().get(200L));
        verify(maintenanceRequestRepository).countByTenantAndOwnerGroupedByProperty(7L, 1L);
        verify(maintenanceRequestRepository, never())
                .countByTenantIdAndPropertyIdAndProperty_OwnerId(7L, 100L, 1L);
        verify(maintenanceRequestRepository, never())
                .countByTenantIdAndPropertyIdAndProperty_OwnerId(7L, 200L, 1L);
    }

    @Test
    void throwsNotFoundWhenOwnerHasNoLeasesWithTenant() {
        when(leaseRepository.findOwnerTenantLeasesWithDetails(7L, 1L)).thenReturn(List.of());

        assertThrows(NoSuchElementException.class, () -> tenantDetailsService.getTenantDetails(7L, 1L));
    }

    private MaintenanceRequestRepository.PropertyMaintenanceCount countRow(Long propertyId, Long count) {
        return new MaintenanceRequestRepository.PropertyMaintenanceCount() {
            @Override
            public Long getPropertyId() {
                return propertyId;
            }

            @Override
            public Long getRequestCount() {
                return count;
            }
        };
    }

    private User user(Long id, UserRole role, String name, String email) {
        User user = new User();
        user.setId(id);
        user.setRole(role);
        user.setName(name);
        user.setEmail(email);
        user.setPhone("5550100");
        return user;
    }

    private Property property(Long id, Long ownerId, String title) {
        Property property = new Property();
        property.setId(id);
        property.setOwnerId(ownerId);
        property.setTitle(title);
        property.setAmenities(Set.of("Parking"));
        return property;
    }

    private Lease lease(Long id, Property property, User tenant, LocalDate startDate) {
        Lease lease = new Lease();
        lease.setId(id);
        lease.setProperty(property);
        lease.setTenant(tenant);
        lease.setStartDate(startDate);
        lease.setMonthlyRent(new BigDecimal("1500.00"));
        lease.setFineGraceDays(5);
        lease.setFinePerDay(BigDecimal.TEN);
        lease.setStatus(LeaseStatus.ACTIVE);
        return lease;
    }
}
