package Tenant.Owner.Management.TOM;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.web.server.ResponseStatusException;

import Tenant.Owner.Management.TOM.Constants.LeaseStatus;
import Tenant.Owner.Management.TOM.Constants.MaintenanceStatus;
import Tenant.Owner.Management.TOM.Constants.RentStatus;
import Tenant.Owner.Management.TOM.Constants.UserRole;
import Tenant.Owner.Management.TOM.Entity.User;
import Tenant.Owner.Management.TOM.Repository.LeaseRepository;
import Tenant.Owner.Management.TOM.Repository.MaintenanceRequestRepository;
import Tenant.Owner.Management.TOM.Repository.NoticeRepository;
import Tenant.Owner.Management.TOM.Repository.RentPaymentRepository;
import Tenant.Owner.Management.TOM.Repository.UserRepository;
import Tenant.Owner.Management.TOM.Service.DashboardService;

@ExtendWith(MockitoExtension.class)
class DashboardServiceTest {
    @Mock
    private UserRepository userRepository;
    @Mock
    private LeaseRepository leaseRepository;
    @Mock
    private RentPaymentRepository rentPaymentRepository;
    @Mock
    private MaintenanceRequestRepository maintenanceRequestRepository;
    @Mock
    private NoticeRepository noticeRepository;

    @InjectMocks
    private DashboardService dashboardService;

    @Test
    void ownerDashboardReturnsScopedCountsAndOutstandingRent() {
        when(userRepository.findById(4L)).thenReturn(Optional.of(user(4L, UserRole.OWNER)));
        when(leaseRepository.countDistinctTenantsByOwnerIdAndStatus(4L, LeaseStatus.ACTIVE)).thenReturn(3L);
        when(rentPaymentRepository.sumOutstandingByOwnerIdAndStatusIn(4L,
                List.of(RentStatus.PENDING, RentStatus.LATE, RentStatus.AWAITING_APPROVAL)))
                .thenReturn(new BigDecimal("2750.00"));
        when(maintenanceRequestRepository.countByProperty_OwnerIdAndStatusIn(4L,
                List.of(MaintenanceStatus.OPEN, MaintenanceStatus.IN_PROGRESS))).thenReturn(2L);

        var dashboard = dashboardService.getOwnerDashboard(4L);

        assertEquals(3L, dashboard.getTenantCount());
        assertEquals(new BigDecimal("2750.00"), dashboard.getPendingRent());
        assertEquals(2L, dashboard.getOpenMaintenanceCount());
    }

    @Test
    void emptyRentAggregateReturnsZero() {
        when(userRepository.findById(4L)).thenReturn(Optional.of(user(4L, UserRole.OWNER)));
        when(leaseRepository.countDistinctTenantsByOwnerIdAndStatus(4L, LeaseStatus.ACTIVE)).thenReturn(0L);
        when(rentPaymentRepository.sumOutstandingByOwnerIdAndStatusIn(4L,
                List.of(RentStatus.PENDING, RentStatus.LATE, RentStatus.AWAITING_APPROVAL)))
                .thenReturn(null);
        when(maintenanceRequestRepository.countByProperty_OwnerIdAndStatusIn(4L,
                List.of(MaintenanceStatus.OPEN, MaintenanceStatus.IN_PROGRESS))).thenReturn(0L);

        var dashboard = dashboardService.getOwnerDashboard(4L);

        assertEquals(BigDecimal.ZERO, dashboard.getPendingRent());
    }

    @Test
    void tenantCannotReadOwnerDashboard() {
        when(userRepository.findById(7L)).thenReturn(Optional.of(user(7L, UserRole.TENANT)));

        assertThrows(ResponseStatusException.class, () -> dashboardService.getOwnerDashboard(7L));
        verify(leaseRepository, never()).countDistinctTenantsByOwnerIdAndStatus(7L, LeaseStatus.ACTIVE);
    }

    @Test
    void getWorkspaceBadgesReturnsCountsForDualRoleUser() {
        User dualRole = user(4L, UserRole.OWNER);
        dualRole.addRole(UserRole.TENANT);
        when(userRepository.findById(4L)).thenReturn(Optional.of(dualRole));
        when(rentPaymentRepository.countByLease_Property_OwnerIdAndStatus(4L, RentStatus.AWAITING_APPROVAL)).thenReturn(2L);
        when(maintenanceRequestRepository.countByProperty_OwnerIdAndStatusIn(4L,
                List.of(MaintenanceStatus.OPEN, MaintenanceStatus.IN_PROGRESS))).thenReturn(3L);
        when(rentPaymentRepository.countByLease_TenantIdAndStatusIn(4L,
                List.of(RentStatus.PENDING, RentStatus.LATE, RentStatus.AWAITING_APPROVAL))).thenReturn(1L);
        when(noticeRepository.countVisibleToTenant(4L, LeaseStatus.ACTIVE)).thenReturn(0L);

        var badges = dashboardService.getWorkspaceBadges(4L);

        assertEquals(2, badges.getOwnerPendingApprovals());
        assertEquals(3, badges.getOwnerOpenTickets());
        assertEquals(1, badges.getTenantPendingRents());
        assertEquals(0, badges.getTenantUnreadNotices());
    }

    @Test
    void ownerDashboardExecutesQueriesConcurrentlyAcrossExecutorThreads() {
        ExecutorService executor = Executors.newFixedThreadPool(3);
        try {
            DashboardService asyncService = new DashboardService(
                    userRepository, leaseRepository, rentPaymentRepository,
                    maintenanceRequestRepository, noticeRepository, executor);
            Set<String> workerThreads = ConcurrentHashMap.newKeySet();

            when(userRepository.findById(4L)).thenReturn(Optional.of(user(4L, UserRole.OWNER)));
            when(leaseRepository.countDistinctTenantsByOwnerIdAndStatus(4L, LeaseStatus.ACTIVE))
                    .thenAnswer(inv -> {
                        workerThreads.add(Thread.currentThread().getName());
                        return 5L;
                    });
            when(rentPaymentRepository.sumOutstandingByOwnerIdAndStatusIn(4L,
                    List.of(RentStatus.PENDING, RentStatus.LATE, RentStatus.AWAITING_APPROVAL)))
                    .thenAnswer(inv -> {
                        workerThreads.add(Thread.currentThread().getName());
                        return new BigDecimal("4200.00");
                    });
            when(maintenanceRequestRepository.countByProperty_OwnerIdAndStatusIn(4L,
                    List.of(MaintenanceStatus.OPEN, MaintenanceStatus.IN_PROGRESS)))
                    .thenAnswer(inv -> {
                        workerThreads.add(Thread.currentThread().getName());
                        return 4L;
                    });

            var dashboard = asyncService.getOwnerDashboard(4L);

            assertEquals(5L, dashboard.getTenantCount());
            assertEquals(new BigDecimal("4200.00"), dashboard.getPendingRent());
            assertEquals(4L, dashboard.getOpenMaintenanceCount());
            assertEquals(false, workerThreads.isEmpty());
            assertEquals(true, workerThreads.stream().noneMatch(t -> t.equals(Thread.currentThread().getName())));
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void workspaceBadgesUnwrapsWorkerExceptionFromCompletionException() {
        ExecutorService executor = Executors.newFixedThreadPool(4);
        try {
            DashboardService asyncService = new DashboardService(
                    userRepository, leaseRepository, rentPaymentRepository,
                    maintenanceRequestRepository, noticeRepository, executor);
            User dualRole = user(4L, UserRole.OWNER);
            dualRole.addRole(UserRole.TENANT);

            when(userRepository.findById(4L)).thenReturn(Optional.of(dualRole));
            when(rentPaymentRepository.countByLease_Property_OwnerIdAndStatus(4L, RentStatus.AWAITING_APPROVAL))
                    .thenReturn(1L);
            when(maintenanceRequestRepository.countByProperty_OwnerIdAndStatusIn(4L,
                    List.of(MaintenanceStatus.OPEN, MaintenanceStatus.IN_PROGRESS)))
                    .thenThrow(new DataAccessResourceFailureException("DB connection dropped"));
            when(rentPaymentRepository.countByLease_TenantIdAndStatusIn(4L,
                    List.of(RentStatus.PENDING, RentStatus.LATE, RentStatus.AWAITING_APPROVAL)))
                    .thenReturn(2L);
            when(noticeRepository.countVisibleToTenant(4L, LeaseStatus.ACTIVE)).thenReturn(3L);

            assertThrows(DataAccessResourceFailureException.class,
                    () -> asyncService.getWorkspaceBadges(4L));
        } finally {
            executor.shutdownNow();
        }
    }

    private User user(Long id, UserRole role) {
        User user = new User();
        user.setId(id);
        user.setRole(role);
        return user;
    }
}