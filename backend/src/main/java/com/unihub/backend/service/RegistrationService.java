package com.unihub.backend.service;

import com.unihub.backend.dto.PageResponse;
import com.unihub.backend.dto.PaymentGatewayResult;
import com.unihub.backend.dto.PaymentResultResponse;
import com.unihub.backend.dto.RegistrationResponse;
import com.unihub.backend.dto.UserRegistrationResponse;
import com.unihub.backend.entity.Payment;
import com.unihub.backend.entity.Registration;
import com.unihub.backend.entity.User;
import com.unihub.backend.entity.Workshop;
import com.unihub.backend.event.WorkshopRegistrationSuccessEvent;
import com.unihub.backend.exception.*;
import com.unihub.backend.repository.PaymentRepository;
import com.unihub.backend.repository.RegistrationRepository;
import com.unihub.backend.repository.UserRepository;
import com.unihub.backend.repository.WorkshopRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j

public class RegistrationService {

    private final WorkshopRepository workshopRepository;
    private final RegistrationRepository registrationRepository;
    private final PaymentRepository paymentRepository;
    private final UserRepository userRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final WorkshopWaitlistService waitlist;

    public static final Duration HOLD_TTL = Duration.ofMinutes(10);
    private static final List<String> OCCUPIED = List.of("PENDING", "SUCCESS");

    @Transactional
    public RegistrationResponse register(Long workshopId, Long userId) {
        User user = userRepository.findById(userId).orElseThrow(() -> new UnauthorizedException("User not found"));

        Workshop w = lockWorkshop(workshopId);

        log.info("🔍 Workshop {} status: {} | now: {}", workshopId, w.getStatus(), LocalDateTime.now());

        if ("CANCELLED".equals(w.getStatus())) {
            log.warn("❌ Workshop {} has been cancelled.", workshopId);
            throw new ConflictException("Workshop has been cancelled and is no longer accepting registrations");
        }

        if (!"PUBLISHED".equals(w.getStatus())) {
            log.warn("❌ Workshop {} not published. Status: {}", workshopId, w.getStatus());
            throw new ConflictException("Workshop is not published");
        }

        // Validate registration time window
        LocalDateTime now = LocalDateTime.now();
        log.info("⏰ Registration time: {} - {} (now: {})", w.getRegistrationStartTime(), w.getRegistrationEndTime(),
                now);
        if (now.isBefore(w.getRegistrationStartTime()) || now.isAfter(w.getRegistrationEndTime())) {
            log.warn("❌ Outside registration window for workshop {}", workshopId);
            throw new ConflictException(
                    "Registration period has ended or not yet started");
        }

        // Prevent duplicate registration for active or pending registrations
        boolean alreadyRegistered = registrationRepository.existsByUserIdAndWorkshopIdAndStatusIn(
                userId, workshopId, OCCUPIED);
        log.info("📋 User {} already has an active registration: {}", userId, alreadyRegistered);
        if (alreadyRegistered) {
            log.warn("❌ User {} already has an active registration for workshop {}", userId, workshopId);
            throw new ConflictException("User already has an active registration for this workshop");
        }

        int available = availableSeats(w);
        boolean free = w.getPrice() == 0L;
        if (available == 0 || (free && (waitlist.hasWaiting(workshopId) || waitlist.hasOffer(workshopId, userId)))) {
            throw new SeatUnavailableException("No slots available");
        }
        w.setRemainingSlots(available - 1);
        workshopRepository.save(w);

        if (free) {
            return confirmFreeRegistration(w, user, null);
        }
        Registration saved = registrationRepository.save(Registration.builder()
                .user(user)
                .workshop(w)
                .status("PENDING")
                .qrCode("PENDING-" + UUID.randomUUID())
                .build());

        String suggestedIdempotencyKey = UUID.randomUUID().toString();
        paymentRepository.save(Payment.builder()
                .registration(saved)
                .amount(w.getPrice())
                .idempotencyKey(suggestedIdempotencyKey)
                .status("PENDING")
                .build());
        return RegistrationResponse.pending(suggestedIdempotencyKey, w.getPrice());
    }

    @Transactional
    public RegistrationResponse acceptWaitlistOffer(long workshopId, long userId, long offerId) {
        Workshop workshop = lockWorkshop(workshopId);
        var offer = waitlist.offer(workshopId, userId, offerId);
        if ("ACCEPTED".equals(offer.status()) && !"CANCELLED".equals(workshop.getStatus())) {
            return registrationRepository.findById(offer.registrationId())
                    .filter(r -> "SUCCESS".equals(r.getStatus()))
                    .map(r -> RegistrationResponse.success(r.getQrCode()))
                    .orElseThrow(() -> new ConflictException("This registration is no longer active"));
        }
        waitlist.requireOpen(workshop, LocalDateTime.now());
        if (!"OFFERED".equals(offer.status())
                || registrationRepository.existsByUserIdAndWorkshopIdAndStatusIn(userId, workshopId, OCCUPIED)) {
            throw new ConflictException("This waitlist offer is no longer available");
        }
        User user = userRepository.findById(userId).orElseThrow(() -> new UnauthorizedException("User not found"));
        return confirmFreeRegistration(workshop, user, offerId);
    }

    private RegistrationResponse confirmFreeRegistration(Workshop workshop, User user, Long offerId) {
        Registration saved = registrationRepository.save(Registration.builder().user(user).workshop(workshop)
                .status("SUCCESS").qrCode(generateQrCode()).build());
        if (offerId != null && !waitlist.accept(workshop, offerId, saved.getId())) {
            throw new ConflictException("This waitlist offer has expired");
        }
        eventPublisher.publishEvent(new WorkshopRegistrationSuccessEvent(saved.getId()));
        return RegistrationResponse.success(saved.getQrCode());
    }

    @Transactional
    public void withdrawFreeRegistration(long registrationId, long userId) {
        long workshopId = registrationRepository.findWorkshopId(registrationId)
                .orElseThrow(() -> new ResourceNotFoundException("Registration not found"));
        Workshop workshop = lockWorkshop(workshopId);
        Registration registration = registrationRepository.findById(registrationId)
                .filter(r -> userId == r.getUser().getId())
                .orElseThrow(() -> new ResourceNotFoundException("Registration not found"));
        if ("CANCELLED".equals(registration.getStatus()) && Long.valueOf(0).equals(workshop.getPrice())) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        waitlist.requireOpen(workshop, now);
        if (!"SUCCESS".equals(registration.getStatus()) || !now.isBefore(workshop.getStartTime())
                || registration.getCheckinRecord() != null) {
            throw new ConflictException("This registration cannot be cancelled");
        }
        registration.setStatus("CANCELLED");
        registrationRepository.save(registration);
        waitlist.advanceLocked(workshop, now);
    }

    record PaymentAttempt(Long id, String key, long amount, boolean closeIfMissing, PaymentResultResponse settled) {}

    @Transactional
    public PaymentAttempt beginPayment(Long workshopId, Long userId, String idempotencyKey, boolean providerAvailable) {
        return beginPayment(workshopId, userId, idempotencyKey, providerAvailable, "MOCK");
    }

    @Transactional
    public PaymentAttempt beginPayment(Long workshopId, Long userId, String idempotencyKey, boolean providerAvailable,
                                       String provider) {
        Workshop workshop = lockWorkshop(workshopId);
        Payment payment = paymentRepository.findByIdempotencyKey(idempotencyKey)
                .filter(p -> workshopId.equals(p.getRegistration().getWorkshop().getId())
                        && userId.equals(p.getRegistration().getUser().getId()))
                .orElseThrow(() -> new ResourceNotFoundException("Payment record not found for idempotency key"));
        Registration registration = payment.getRegistration();

        if (List.of("COMPLETED", "FAILED").contains(payment.getStatus())) {
            return new PaymentAttempt(payment.getId(), idempotencyKey, 0, false, storedPaymentResult(payment));
        }
        if ("PROCESSING".equals(payment.getStatus()) && !provider.equals(payment.getProvider())) {
            throw new ConflictException("Payment is awaiting reconciliation with its original provider");
        }
        if (!providerAvailable) {
            throw new PaymentGatewayUnavailableException("Payment gateway unavailable");
        }
        if ("CANCELLED".equals(workshop.getStatus())) {
            throw new ConflictException("Workshop has been cancelled. Payment cannot be processed.");
        }
        if (!"PENDING".equals(registration.getStatus()) ||
                !List.of("PENDING", "PROCESSING").contains(payment.getStatus())) {
            throw new ConflictException("Registration no longer has an active seat hold");
        }
        boolean expired = holdExpired(registration);
        if ("PENDING".equals(payment.getStatus())) {
            if (expired) {
                throw new ConflictException("Registration no longer has an active seat hold");
            }
            payment.setStatus("PROCESSING");
            payment.setProvider(provider);
            paymentRepository.save(payment);
        }
        return new PaymentAttempt(payment.getId(), idempotencyKey, payment.getAmount(), expired, null);
    }

    @Transactional(readOnly = true)
    public Optional<PaymentAttempt> reconciliationAttempt(Long paymentId) {
        return paymentRepository.findById(paymentId)
                .filter(p -> "PROCESSING".equals(p.getStatus()) && "MOCK".equals(p.getProvider()))
                .map(p -> new PaymentAttempt(p.getId(), p.getIdempotencyKey(), p.getAmount(),
                        !"PENDING".equals(p.getRegistration().getStatus()) || holdExpired(p.getRegistration()), null));
    }

    @Transactional
    public PaymentResultResponse settlePayment(Long paymentId, PaymentGatewayResult result) {
        return settlePayment(paymentId, result, false);
    }

    @Transactional
    public PaymentResultResponse settlePayment(Long paymentId, PaymentGatewayResult result, boolean requireActiveHold) {
        Long workshopId = paymentRepository.findWorkshopId(paymentId)
                .orElseThrow(() -> new ResourceNotFoundException("Payment record not found"));
        Workshop workshop = lockWorkshop(workshopId);
        Payment payment = paymentRepository.findById(paymentId)
                .orElseThrow(() -> new ResourceNotFoundException("Payment record not found"));
        if (!"PROCESSING".equals(payment.getStatus())) {
            return storedPaymentResult(payment);
        }
        Registration registration = payment.getRegistration();
        if (result.isSuccess()) {
            payment.setTransactionId(result.getTransactionId());
            if ("CANCELLED".equals(workshop.getStatus()) || !"PENDING".equals(registration.getStatus())
                    || (requireActiveHold && holdExpired(registration))) {
                payment.setStatus("REFUND_REQUIRED");
                paymentRepository.save(payment);
                if ("PENDING".equals(registration.getStatus())) {
                    cancelHold(workshop, registration, Optional.empty());
                }
                return storedPaymentResult(payment);
            }
            payment.setStatus("COMPLETED");
            paymentRepository.save(payment);
            registration.setStatus("SUCCESS");
            registration.setQrCode(generateQrCode());
            registrationRepository.save(registration);
            eventPublisher.publishEvent(new WorkshopRegistrationSuccessEvent(registration.getId()));
            return storedPaymentResult(payment);
        }

        String reason = result.getFailureReason() != null ? result.getFailureReason() : "payment_failed";
        boolean closed = PaymentGatewayClient.ATTEMPT_CLOSED.equals(reason);
        payment.setStatus(closed ? "CANCELLED" : "FAILED");
        payment.setFailureReason(reason);
        paymentRepository.save(payment);
        if ("PENDING".equals(registration.getStatus())) {
            registration.setStatus(closed ? "CANCELLED" : "FAILED");
            registrationRepository.save(registration);
            syncAvailability(workshop);
        }
        return storedPaymentResult(payment);
    }

    @Transactional
    public void releaseExpiredStripeHold(Long paymentId) {
        var workshopId = paymentRepository.findWorkshopId(paymentId)
                .orElseThrow(() -> new ResourceNotFoundException("Payment record not found"));
        var workshop = lockWorkshop(workshopId);
        paymentRepository.findById(paymentId)
                .filter(p -> "STRIPE_SANDBOX".equals(p.getProvider()) && "PROCESSING".equals(p.getStatus()))
                .map(Payment::getRegistration)
                .filter(r -> "PENDING".equals(r.getStatus()) && holdExpired(r))
                .ifPresent(r -> cancelHold(workshop, r, Optional.empty()));
    }

    private PaymentResultResponse storedPaymentResult(Payment payment) {
        return switch (payment.getStatus()) {
            case "COMPLETED" -> PaymentResultResponse.success(payment.getTransactionId(), payment.getRegistration().getQrCode());
            case "FAILED" -> PaymentResultResponse.failed(payment.getFailureReason());
            default -> PaymentResultResponse.failed(PaymentGatewayClient.ATTEMPT_CLOSED);
        };
    }

    private boolean holdExpired(Registration registration) {
        return !registration.getCreatedAt().plus(HOLD_TTL).isAfter(LocalDateTime.now());
    }

    @Transactional(readOnly = true)
    public List<UserRegistrationResponse> getUserRegistrations(Long userId) {
        List<Registration> registrations = registrationRepository.findAllByUserIdWithWorkshop(userId);

        if (registrations.isEmpty()) {
            return List.of();
        }

        List<Long> registrationIds = registrations.stream().map(Registration::getId).toList();
        Map<Long, String> paymentsByRegistrationId = paymentRepository.findByRegistrationIdIn(registrationIds).stream()
                .collect(Collectors.toMap(p -> p.getRegistration().getId(), Payment::getIdempotencyKey));

        return registrations.stream()
                .map(registration -> UserRegistrationResponse.builder()
                        .registrationId(registration.getId())
                        .workshopId(registration.getWorkshop().getId())
                        .title(registration.getWorkshop().getTitle())
                        .status(registration.getStatus())
                .qrCode("SUCCESS".equals(registration.getStatus()) ? registration.getQrCode() : null)
                .paymentIdempotencyKey(paymentsByRegistrationId.get(registration.getId()))
                .startTime(registration.getWorkshop().getStartTime())
                .endTime(registration.getWorkshop().getEndTime())
                        .createdAt(registration.getCreatedAt())
                        .price(registration.getWorkshop().getPrice())
                        .build())
                .toList();
    }

    /**
     * Paginated version of getUserRegistrations (default page size: 12).
     *
     * @param userId the authenticated user's ID
     * @param page   0-indexed page number
     * @param size   number of items per page (default 12)
     */
    @Transactional(readOnly = true)
    public PageResponse<UserRegistrationResponse> getUserRegistrations(Long userId, int page, int size) {
        org.springframework.data.domain.Page<Registration> regPage =
                registrationRepository.findAllByUserIdWithWorkshop(userId,
                        org.springframework.data.domain.PageRequest.of(page, size));

        List<Long> registrationIds = regPage.getContent().stream().map(Registration::getId).toList();
        Map<Long, String> paymentsByRegistrationId = registrationIds.isEmpty()
                ? Map.of()
                : paymentRepository.findByRegistrationIdIn(registrationIds).stream()
                .collect(Collectors.toMap(p -> p.getRegistration().getId(), Payment::getIdempotencyKey));

        List<UserRegistrationResponse> content = regPage.getContent().stream()
                .map(registration -> UserRegistrationResponse.builder()
                        .registrationId(registration.getId())
                        .workshopId(registration.getWorkshop().getId())
                        .title(registration.getWorkshop().getTitle())
                        .status(registration.getStatus())
                        .qrCode("SUCCESS".equals(registration.getStatus()) ? registration.getQrCode() : null)
                        .paymentIdempotencyKey(paymentsByRegistrationId.get(registration.getId()))
                        .startTime(registration.getWorkshop().getStartTime())
                        .endTime(registration.getWorkshop().getEndTime())
                        .createdAt(registration.getCreatedAt())
                        .price(registration.getWorkshop().getPrice())
                        .build())
                .toList();

        return PageResponse.<UserRegistrationResponse>builder()
                .content(content)
                .page(regPage.getNumber())
                .size(regPage.getSize())
                .totalElements(regPage.getTotalElements())
                .totalPages(regPage.getTotalPages())
                .last(regPage.isLast())
                .build();
    }

    @Transactional
    public void cancelRegistration(Long workshopId, Long userId) {
        Workshop workshop = lockWorkshop(workshopId);
        Registration registration = registrationRepository.findByUserIdAndWorkshopIdAndStatus(userId, workshopId, "PENDING")
                .orElseThrow(() -> new ResourceNotFoundException("Pending registration not found"));
        var payment = paymentRepository.findByRegistrationId(registration.getId());
        if (payment.filter(p -> "PROCESSING".equals(p.getStatus())).isPresent()) {
            throw new ConflictException("Payment is awaiting reconciliation");
        }
        cancelHold(workshop, registration, payment);
    }

    @Transactional
    public void expirePendingRegistration(Long registrationId, LocalDateTime cutoff) {
        var workshopId = registrationRepository.findWorkshopId(registrationId);
        if (workshopId.isEmpty()) {
            return;
        }
        Workshop workshop = lockWorkshop(workshopId.get());
        registrationRepository.findById(registrationId)
                .filter(r -> "PENDING".equals(r.getStatus()) && !r.getCreatedAt().isAfter(cutoff))
                .ifPresent(r -> {
                    var payment = paymentRepository.findByRegistrationId(r.getId());
                    if (payment.filter(p -> "PROCESSING".equals(p.getStatus())).isEmpty()) {
                        cancelHold(workshop, r, payment);
                    }
                });
    }

    private void cancelHold(Workshop workshop, Registration registration, Optional<Payment> payment) {
        registration.setStatus("CANCELLED");
        registrationRepository.save(registration);
        payment
                .filter(p -> "PENDING".equals(p.getStatus()))
                .ifPresent(p -> {
                    p.setStatus("CANCELLED");
                    paymentRepository.save(p);
                });
        syncAvailability(workshop);
    }

    private Workshop lockWorkshop(Long workshopId) {
        return workshopRepository.findByIdForUpdate(workshopId)
                .orElseThrow(() -> new ResourceNotFoundException("Workshop not found"));
    }

    private int availableSeats(Workshop workshop) {
        long occupied = registrationRepository.countByWorkshopIdAndStatusIn(workshop.getId(), OCCUPIED);
        long offers = Long.valueOf(0).equals(workshop.getPrice()) ? waitlist.heldSeats(workshop.getId()) : 0;
        return (int) Math.max(0, workshop.getTotalSlots() - occupied - offers);
    }

    private void syncAvailability(Workshop workshop) {
        workshop.setRemainingSlots(availableSeats(workshop));
        workshopRepository.save(workshop);
    }

    private String generateQrCode() {
        return "QR-" + UUID.randomUUID();
    }
}
