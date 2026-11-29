package Tenant.Owner.Management.TOM;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

import Tenant.Owner.Management.TOM.Constants.LeaseStatus;
import Tenant.Owner.Management.TOM.Entity.Lease;
import Tenant.Owner.Management.TOM.Entity.RentPayment;
import Tenant.Owner.Management.TOM.Repository.LeaseRepository;
import Tenant.Owner.Management.TOM.Repository.RentPaymentRepository;
import Tenant.Owner.Management.TOM.Repository.UserRepository;
import Tenant.Owner.Management.TOM.Service.RentService;

@ExtendWith(MockitoExtension.class)
class RentGenerationTest {
    @Mock
    private RentPaymentRepository rentPaymentRepository;
    @Mock
    private LeaseRepository leaseRepository;
    @Mock
    private UserRepository userRepository;
    @Spy
    private Clock clock = Clock.fixed(Instant.parse("2026-03-15T04:30:00Z"), ZoneId.of("Asia/Kolkata"));

    @InjectMocks
    private RentService rentService;

    @Test
    void generatesRentWhenMonthlyDueDateHasArrived() {
        Lease lease = lease(LocalDate.now(clock).minusMonths(1));
        when(rentPaymentRepository.existsByLeaseIdAndForMonth(12L,
                lease.getStartDate().format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM"))))
                .thenReturn(false);

        int created = rentService.generateRentForLease(lease);

        assertEquals(1, created);
        verify(rentPaymentRepository).save(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void doesNotGenerateRentBeforeFirstMonthlyDueDate() {
        Lease lease = lease(LocalDate.now(clock));

        int created = rentService.generateRentForLease(lease);

        assertEquals(0, created);
        verify(rentPaymentRepository, never()).save(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void generatesFutureCycleAtUpdatedLeaseRentWhileLeavingExistingCycleUntouched() {
        // Clock is 2026-03-15; lease started 2026-01-15 -> cycles 2026-01 (already exists) and 2026-02 (new)
        Lease lease = lease(LocalDate.of(2026, 1, 15));
        lease.setMonthlyRent(new BigDecimal("30000.00"));
        when(rentPaymentRepository.existsByLeaseIdAndForMonth(12L, "2026-01")).thenReturn(true);
        when(rentPaymentRepository.existsByLeaseIdAndForMonth(12L, "2026-02")).thenReturn(false);

        int created = rentService.generateRentForLease(lease);

        assertEquals(1, created);
        ArgumentCaptor<RentPayment> captor = ArgumentCaptor.forClass(RentPayment.class);
        verify(rentPaymentRepository, times(1)).save(captor.capture());
        assertEquals("2026-02", captor.getValue().getForMonth());
        assertEquals(new BigDecimal("30000.00"), captor.getValue().getAmount());
    }

    @Test
    void generationResultDistinguishesCheckedLeasesFromCreatedRentRecords() {
        Lease lease = lease(LocalDate.now(clock));
        when(leaseRepository.findByStatus(LeaseStatus.ACTIVE)).thenReturn(List.of(lease));
        when(rentPaymentRepository.findByLeaseIdOrderByDueDateDesc(12L)).thenReturn(List.of());

        RentService.RentGenerationResult result = rentService.runDailyRentJob();

        assertEquals(1, result.leasesChecked());
        assertEquals(0, result.rentRecordsCreated());
    }

    @Test
    void ownerGenerationChecksOnlyThatOwnersActiveLeases() {
        long ownerId = 24L;
        Lease ownerLease = lease(LocalDate.now(clock));
        when(leaseRepository.findByProperty_OwnerIdAndStatus(ownerId, LeaseStatus.ACTIVE))
                .thenReturn(List.of(ownerLease));
        when(rentPaymentRepository.findByLeaseIdOrderByDueDateDesc(12L)).thenReturn(List.of());

        RentService.RentGenerationResult result = rentService.generateRentForOwner(ownerId);

        assertEquals(1, result.leasesChecked());
        assertEquals(0, result.rentRecordsCreated());
        verify(leaseRepository).findByProperty_OwnerIdAndStatus(ownerId, LeaseStatus.ACTIVE);
        verify(leaseRepository, never()).findByStatus(LeaseStatus.ACTIVE);
    }

    @Test
    void dailyRentJobProcessesMultipleLeasesInSeparateTransactionsConcurrently() {
        ExecutorService executor = Executors.newFixedThreadPool(4);
        AtomicInteger txExecutions = new AtomicInteger();
        Set<String> workerThreads = ConcurrentHashMap.newKeySet();
        TransactionOperations trackingTx = new TransactionOperations() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                txExecutions.incrementAndGet();
                workerThreads.add(Thread.currentThread().getName());
                return action.doInTransaction(new SimpleTransactionStatus());
            }
        };

        try {
            RentService parallelService = new RentService(
                    rentPaymentRepository, leaseRepository, userRepository, clock, executor, trackingTx);

            Lease lease1 = lease(101L, LocalDate.now(clock).minusMonths(1));
            Lease lease2 = lease(102L, LocalDate.now(clock).minusMonths(1));
            Lease lease3 = lease(103L, LocalDate.now(clock));

            when(leaseRepository.findByStatus(LeaseStatus.ACTIVE)).thenReturn(List.of(lease1, lease2, lease3));
            when(rentPaymentRepository.existsByLeaseIdAndForMonth(101L, "2026-02")).thenReturn(false);
            when(rentPaymentRepository.existsByLeaseIdAndForMonth(102L, "2026-02")).thenReturn(false);
            when(rentPaymentRepository.findByLeaseIdOrderByDueDateDesc(101L)).thenReturn(List.of());
            when(rentPaymentRepository.findByLeaseIdOrderByDueDateDesc(102L)).thenReturn(List.of());
            when(rentPaymentRepository.findByLeaseIdOrderByDueDateDesc(103L)).thenReturn(List.of());

            RentService.RentGenerationResult result = parallelService.runDailyRentJob();

            assertEquals(3, result.leasesChecked());
            assertEquals(2, result.rentRecordsCreated());
            assertEquals(3, txExecutions.get());
            verify(rentPaymentRepository, times(2)).save(any());
            assertTrue(workerThreads.stream().noneMatch(t -> t.equals(Thread.currentThread().getName())));
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void dailyRentJobIsolatesSingleLeaseFailureSoHealthyLeasesCommit() {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        TransactionOperations passthroughTx = new TransactionOperations() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                return action.doInTransaction(new SimpleTransactionStatus());
            }
        };

        try {
            RentService parallelService = new RentService(
                    rentPaymentRepository, leaseRepository, userRepository, clock, executor, passthroughTx);

            Lease failingLease = lease(201L, LocalDate.now(clock).minusMonths(1));
            Lease healthyLease = lease(202L, LocalDate.now(clock).minusMonths(1));

            when(leaseRepository.findByStatus(LeaseStatus.ACTIVE)).thenReturn(List.of(failingLease, healthyLease));
            when(rentPaymentRepository.existsByLeaseIdAndForMonth(201L, "2026-02"))
                    .thenThrow(new DataAccessResourceFailureException("Simulated lease error"));
            when(rentPaymentRepository.existsByLeaseIdAndForMonth(202L, "2026-02")).thenReturn(false);
            when(rentPaymentRepository.findByLeaseIdOrderByDueDateDesc(202L)).thenReturn(List.of());

            RentService.RentGenerationResult result = parallelService.runDailyRentJob();

            assertEquals(2, result.leasesChecked());
            assertEquals(1, result.rentRecordsCreated());
            verify(rentPaymentRepository, times(1)).save(any());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void generateRentForOwnerPropagatesUnwrappedFailureAfterSettlingAllFutures() {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        TransactionOperations passthroughTx = new TransactionOperations() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                return action.doInTransaction(new SimpleTransactionStatus());
            }
        };

        try {
            RentService parallelService = new RentService(
                    rentPaymentRepository, leaseRepository, userRepository, clock, executor, passthroughTx);

            Lease failingLease = lease(301L, LocalDate.now(clock).minusMonths(1));
            Lease healthyLease = lease(302L, LocalDate.now(clock).minusMonths(1));

            when(leaseRepository.findByProperty_OwnerIdAndStatus(24L, LeaseStatus.ACTIVE))
                    .thenReturn(List.of(failingLease, healthyLease));
            when(rentPaymentRepository.existsByLeaseIdAndForMonth(301L, "2026-02"))
                    .thenThrow(new DataAccessResourceFailureException("Owner lease error"));
            when(rentPaymentRepository.existsByLeaseIdAndForMonth(302L, "2026-02")).thenReturn(false);
            when(rentPaymentRepository.findByLeaseIdOrderByDueDateDesc(302L)).thenReturn(List.of());

            assertThrows(DataAccessResourceFailureException.class,
                    () -> parallelService.generateRentForOwner(24L));
            verify(rentPaymentRepository, times(1)).save(any());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void nextBillingDateHandlesAnniversaryMonthEndClampingAndFutureStart() {
        assertEquals(LocalDate.of(2026, 3, 20),
                RentService.nextBillingDate(LocalDate.of(2026, 1, 20), LocalDate.of(2026, 3, 15)));
        // On anniversary day itself, that cycle is already due, so next rent moves to next month
        assertEquals(LocalDate.of(2026, 4, 15),
                RentService.nextBillingDate(LocalDate.of(2026, 2, 15), LocalDate.of(2026, 3, 15)));
        // Month-end clamping keeps original anchor day for subsequent 31-day months
        assertEquals(LocalDate.of(2026, 3, 31),
                RentService.nextBillingDate(LocalDate.of(2026, 1, 31), LocalDate.of(2026, 2, 28)));
        // Future start date still bills one month after start
        assertEquals(LocalDate.of(2027, 1, 10),
                RentService.nextBillingDate(LocalDate.of(2026, 12, 10), LocalDate.of(2026, 11, 29)));
    }

    private Lease lease(LocalDate startDate) {
        return lease(12L, startDate);
    }

    private Lease lease(Long id, LocalDate startDate) {
        Lease lease = new Lease();
        lease.setId(id);
        lease.setStartDate(startDate);
        lease.setMonthlyRent(new BigDecimal("18000.00"));
        lease.setFineGraceDays(5);
        lease.setFinePerDay(BigDecimal.ZERO);
        return lease;
    }
}
