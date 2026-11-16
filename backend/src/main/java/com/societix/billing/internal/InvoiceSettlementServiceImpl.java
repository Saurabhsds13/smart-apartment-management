package com.societix.billing.internal;

import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.societix.billing.api.InvoiceSettlementService;
import com.societix.billing.api.InvoiceStatus;
import com.societix.billing.api.PayableInvoice;
import com.societix.common.api.ConflictException;
import com.societix.common.api.NotFoundException;
import com.societix.tenancy.api.TenantContext;
import com.societix.tenancy.api.TenantDataScope;

/**
 * Default {@link InvoiceSettlementService} (task 25.1). Locks invoice rows with
 * {@code SELECT ... FOR UPDATE} and moves the status only; the billed facts stay untouched
 * (V16 trigger and {@code updatable = false} columns).
 */
@Service
class InvoiceSettlementServiceImpl implements InvoiceSettlementService {

    private final InvoiceRepository invoices;
    private final TenantContext tenantContext;
    private final TenantDataScope tenantDataScope;

    InvoiceSettlementServiceImpl(InvoiceRepository invoices, TenantContext tenantContext,
                                 TenantDataScope tenantDataScope) {
        this.invoices = invoices;
        this.tenantContext = tenantContext;
        this.tenantDataScope = tenantDataScope;
    }

    @Override
    @Transactional(readOnly = true)
    public List<PayableInvoice> findInvoices(Collection<UUID> invoiceIds) {
        tenantDataScope.activate();
        if (invoiceIds == null || invoiceIds.isEmpty()) {
            return List.of();
        }
        return invoices.findBySocietyIdAndIdInOrderByBillingPeriodAscIdAsc(
                tenantContext.currentSocietyId(), invoiceIds).stream()
                .map(InvoiceSettlementServiceImpl::view).toList();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<PayableInvoice> lockInvoices(Collection<UUID> invoiceIds) {
        tenantDataScope.activate();
        if (invoiceIds == null || invoiceIds.isEmpty()) {
            return List.of();
        }
        return invoices.lockBySocietyIdAndIdIn(tenantContext.currentSocietyId(), invoiceIds).stream()
                .map(InvoiceSettlementServiceImpl::view).toList();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<PayableInvoice> lockOpenInvoicesOfFlat(UUID flatId) {
        tenantDataScope.activate();
        if (flatId == null) {
            return List.of();
        }
        return invoices.lockOpenByFlat(tenantContext.currentSocietyId(), flatId,
                List.of(InvoiceStatus.ISSUED.code(), InvoiceStatus.PARTIALLY_PAID.code())).stream()
                .map(InvoiceSettlementServiceImpl::view).toList();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void updateStatus(UUID invoiceId, InvoiceStatus status) {
        tenantDataScope.activate();
        if (status == null || !EnumSet.of(InvoiceStatus.ISSUED, InvoiceStatus.PARTIALLY_PAID, InvoiceStatus.PAID)
                .contains(status)) {
            throw new IllegalArgumentException("A settlement can only set issued, partially_paid or paid");
        }
        Invoice invoice = invoices.findBySocietyIdAndId(tenantContext.currentSocietyId(), invoiceId)
                .orElseThrow(() -> new NotFoundException("The requested resource was not found."));
        if (invoice.getStatus() == InvoiceStatus.VOID) {
            throw new ConflictException("A void invoice cannot be paid.");
        }
        invoice.applySettlementStatus(status);
        invoices.saveAndFlush(invoice);
    }

    private static PayableInvoice view(Invoice i) {
        return new PayableInvoice(i.getId(), i.getFlatId(), i.getBillingPeriod(), i.getTotal(), i.getStatus());
    }
}
