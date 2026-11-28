package Tenant.Owner.Management.TOM.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import Tenant.Owner.Management.TOM.Config.ConcurrencySupport;
import Tenant.Owner.Management.TOM.Constants.LeaseStatus;
import Tenant.Owner.Management.TOM.Constants.MaintenanceStatus;
import Tenant.Owner.Management.TOM.Constants.RentStatus;
import Tenant.Owner.Management.TOM.Constants.UserRole;
import Tenant.Owner.Management.TOM.DTO.OwnerDashboardResponse;
import Tenant.Owner.Management.TOM.DTO.WorkspaceBadgesResponse;
import Tenant.Owner.Management.TOM.Entity.User;
import Tenant.Owner.Management.TOM.Repository.LeaseRepository;
import Tenant.Owner.Management.TOM.Repository.MaintenanceRequestRepository;
import Tenant.Owner.Management.TOM.Repository.NoticeRepository;
import Tenant.Owner.Management.TOM.Repository.RentPaymentRepository;
import Tenant.Owner.Management.TOM.Repository.UserRepository;

@Service
public class DashboardService {
    private final UserRepository userRepository;
    private final LeaseRepository leaseRepository;
    private final RentPaymentRepository rentPaymentRepository;
    private final MaintenanceRequestRepository maintenanceRequestRepository;
    private final NoticeRepository noticeRepository;
    private final Executor dashboardExecutor;

    public DashboardService(UserRepository userRepository, LeaseRepository leaseRepository,
            RentPaymentRepository rentPaymentRepository,
            MaintenanceRequestRepository maintenanceRequestRepository,
            NoticeRepository noticeRepository) {
        this(userRepository, leaseRepository, rentPaymentRepository,
                maintenanceRequestRepository, noticeRepository, Runnable::run);
    }

    @Autowired
    public DashboardService(UserRepository userRepository, LeaseRepository leaseRepository,
            RentPaymentRepository rentPaymentRepository,
            MaintenanceRequestRepository maintenanceRequestRepository,
            NoticeRepository noticeRepository,
            @Qualifier("dashboardExecutor") Executor dashboardExecutor) {
        this.userRepository = userRepository;
        this.leaseRepository = leaseRepository;
        this.rentPaymentRepository = rentPaymentRepository;
        this.maintenanceRequestRepository = maintenanceRequestRepository;
        this.noticeRepository = noticeRepository;
        this.dashboardExecutor = Objects.requireNonNullElse(dashboardExecutor, Runnable::run);
    }

    public OwnerDashboardResponse getOwnerDashboard(Long ownerId) {
        User owner = userRepository.findById(ownerId)
                .orElseThrow(() -> new NoSuchElementException("User not found: " + ownerId));
        if (!owner.hasRole(UserRole.OWNER)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "This action is not allowed for this user role");
        }

        CompletableFuture<Long> tenantCountFuture = CompletableFuture.supplyAsync(
                () -> leaseRepository.countDistinctTenantsByOwnerIdAndStatus(ownerId, LeaseStatus.ACTIVE),
                dashboardExecutor);
        CompletableFuture<BigDecimal> pendingRentFuture = CompletableFuture.supplyAsync(
                () -> rentPaymentRepository.sumOutstandingByOwnerIdAndStatusIn(ownerId,
                        List.of(RentStatus.PENDING, RentStatus.LATE, RentStatus.AWAITING_APPROVAL)),
                dashboardExecutor);
        CompletableFuture<Long> openMaintenanceFuture = CompletableFuture.supplyAsync(
                () -> maintenanceRequestRepository.countByProperty_OwnerIdAndStatusIn(ownerId,
                        List.of(MaintenanceStatus.OPEN, MaintenanceStatus.IN_PROGRESS)),
                dashboardExecutor);

        ConcurrencySupport.awaitAll(tenantCountFuture, pendingRentFuture, openMaintenanceFuture);

        OwnerDashboardResponse response = new OwnerDashboardResponse();
        response.setTenantCount(tenantCountFuture.join());
        BigDecimal pendingRent = pendingRentFuture.join();
        response.setPendingRent(pendingRent != null ? pendingRent : BigDecimal.ZERO);
        response.setOpenMaintenanceCount(openMaintenanceFuture.join());
        return response;
    }

    public WorkspaceBadgesResponse getWorkspaceBadges(Long userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new NoSuchElementException("User not found: " + userId));

        WorkspaceBadgesResponse response = new WorkspaceBadgesResponse();
        boolean isOwner = user.hasRole(UserRole.OWNER);
        boolean isTenant = user.hasRole(UserRole.TENANT);

        List<CompletableFuture<?>> futures = new ArrayList<>(4);
        CompletableFuture<Long> pendingApprovalsFuture = null;
        CompletableFuture<Long> openTicketsFuture = null;
        CompletableFuture<Long> pendingRentsFuture = null;
        CompletableFuture<Long> visibleNoticesFuture = null;

        if (isOwner) {
            pendingApprovalsFuture = CompletableFuture.supplyAsync(
                    () -> rentPaymentRepository.countByLease_Property_OwnerIdAndStatus(
                            userId, RentStatus.AWAITING_APPROVAL),
                    dashboardExecutor);
            openTicketsFuture = CompletableFuture.supplyAsync(
                    () -> maintenanceRequestRepository.countByProperty_OwnerIdAndStatusIn(
                            userId, List.of(MaintenanceStatus.OPEN, MaintenanceStatus.IN_PROGRESS)),
                    dashboardExecutor);
            futures.add(pendingApprovalsFuture);
            futures.add(openTicketsFuture);
        }

        if (isTenant) {
            pendingRentsFuture = CompletableFuture.supplyAsync(
                    () -> rentPaymentRepository.countByLease_TenantIdAndStatusIn(
                            userId, List.of(RentStatus.PENDING, RentStatus.LATE, RentStatus.AWAITING_APPROVAL)),
                    dashboardExecutor);
            visibleNoticesFuture = CompletableFuture.supplyAsync(
                    () -> noticeRepository.countVisibleToTenant(userId, LeaseStatus.ACTIVE),
                    dashboardExecutor);
            futures.add(pendingRentsFuture);
            futures.add(visibleNoticesFuture);
        }

        ConcurrencySupport.awaitAll(futures);

        if (isOwner) {
            response.setOwnerPendingApprovals(Math.toIntExact(pendingApprovalsFuture.join()));
            response.setOwnerOpenTickets(Math.toIntExact(openTicketsFuture.join()));
        }

        if (isTenant) {
            response.setTenantPendingRents(Math.toIntExact(pendingRentsFuture.join()));
            response.setTenantUnreadNotices(Math.toIntExact(visibleNoticesFuture.join()));
        }

        return response;
    }
}