package com.lifecontrol.api.paymentmethod.service;

import com.lifecontrol.api.paymentmethod.dto.PaymentMethodRequest;
import com.lifecontrol.api.paymentmethod.dto.PaymentMethodResponse;
import com.lifecontrol.api.paymentmethod.exception.DuplicatePaymentMethodException;
import com.lifecontrol.api.paymentmethod.exception.PaymentMethodNotFoundException;
import com.lifecontrol.api.paymentmethod.model.PaymentMethod;
import com.lifecontrol.api.paymentmethod.repository.PaymentMethodRepository;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PaymentMethodService {

    private static final Logger logger = LoggerFactory.getLogger(PaymentMethodService.class);

    private final PaymentMethodRepository repository;

    public PaymentMethodService(PaymentMethodRepository repository) {
        this.repository = repository;
    }

    @Cacheable(value = "paymentMethods")
    @Transactional(readOnly = true)
    public List<PaymentMethodResponse> getAllPaymentMethods() {
        return repository.findAllByOrderByPaymentMethodNameAsc().stream()
                .map(this::toResponse)
                .toList();
    }

    @Cacheable(value = "paymentMethods", key = "#id")
    @Transactional(readOnly = true)
    public PaymentMethodResponse getPaymentMethodById(UUID id) {
        return repository.findById(id).map(this::toResponse).orElseThrow(() -> new PaymentMethodNotFoundException(id));
    }

    @CacheEvict(value = "paymentMethods", allEntries = true)
    @Transactional
    public PaymentMethodResponse createPaymentMethod(PaymentMethodRequest request) {
        logger.info("Creating payment method with name: {}", request.paymentMethodName());

        if (repository.existsByPaymentMethodNameIgnoreCase(request.paymentMethodName())) {
            throw new DuplicatePaymentMethodException(request.paymentMethodName());
        }

        var paymentMethod = toEntity(request);
        var saved = repository.save(paymentMethod);
        logger.info("Payment method created successfully with id: {}", saved.getId());

        return toResponse(saved);
    }

    @CacheEvict(value = "paymentMethods", allEntries = true)
    @Transactional
    public PaymentMethodResponse updatePaymentMethod(UUID id, PaymentMethodRequest request) {
        logger.info("Updating payment method with id: {}", id);

        var paymentMethod = repository.findById(id).orElseThrow(() -> new PaymentMethodNotFoundException(id));

        // Check duplicate name excluding current entity
        var existing = repository.findByPaymentMethodNameIgnoreCase(request.paymentMethodName());
        if (existing.isPresent() && !existing.get().getId().equals(id)) {
            throw new DuplicatePaymentMethodException(request.paymentMethodName());
        }

        paymentMethod.setPaymentMethodName(request.paymentMethodName());
        paymentMethod.setPaymentMethodShortName(request.paymentMethodShortName());
        paymentMethod.setEnabled(request.enabled());
        // An edit states the whole method, because there is no PATCH-merge here: leaving this line out would
        // silently turn a cash method into a non-cash one on the next rename (D-b).
        paymentMethod.setIsCash(request.isCash());
        // Same contract, and the same reason stated in the opposite direction: this one is a fiscal value, so
        // omitting it either keeps a stale code or clears the one that makes the method invoiceable. The
        // request states it, `null` included, and D4 of `odd/tasks/cfdi-payment-form.md` names the consequence.
        paymentMethod.setSatPaymentFormCode(request.satPaymentFormCode());

        var updated = repository.save(paymentMethod);
        logger.info("Payment method updated successfully with id: {}", updated.getId());

        return toResponse(updated);
    }

    @CacheEvict(value = "paymentMethods", allEntries = true)
    @Transactional
    public void deletePaymentMethod(UUID id) {
        logger.info("Deleting payment method with id: {}", id);

        var paymentMethod = repository.findById(id).orElseThrow(() -> new PaymentMethodNotFoundException(id));

        repository.delete(paymentMethod);
        logger.info("Payment method deleted: id={}, name={}", id, paymentMethod.getPaymentMethodName());
    }

    @CacheEvict(value = "paymentMethods", allEntries = true)
    @Transactional
    public PaymentMethodResponse setPaymentMethodEnabled(UUID id, boolean enabled) {
        logger.info("Setting payment method enabled={} for id: {}", enabled, id);

        var paymentMethod = repository.findById(id).orElseThrow(() -> new PaymentMethodNotFoundException(id));

        paymentMethod.setEnabled(enabled);
        var saved = repository.save(paymentMethod);

        return toResponse(saved);
    }

    private PaymentMethod toEntity(PaymentMethodRequest request) {
        return PaymentMethod.builder()
                .paymentMethodName(request.paymentMethodName())
                .paymentMethodShortName(request.paymentMethodShortName())
                .enabled(request.enabled())
                .isCash(request.isCash())
                .satPaymentFormCode(request.satPaymentFormCode())
                .build();
    }

    private PaymentMethodResponse toResponse(PaymentMethod paymentMethod) {
        return new PaymentMethodResponse(
                paymentMethod.getId(),
                paymentMethod.getPaymentMethodName(),
                paymentMethod.getPaymentMethodShortName(),
                paymentMethod.getEnabled(),
                paymentMethod.getIsCash(),
                paymentMethod.getCreatedAt(),
                paymentMethod.getUpdatedAt(),
                paymentMethod.getSatPaymentFormCode());
    }
}
