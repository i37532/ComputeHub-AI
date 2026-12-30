package com.computehub.quota;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** One short transaction per package. A duplicate rolls back the whole chunk before replay. */
@Repository
@RequiredArgsConstructor
@ConditionalOnProperty(name = "computehub.infra.mode", havingValue = "real")
public class QuotaOrderBatchWriter {
    private final JdbcTemplate jdbc;

    @Transactional
    public void persist(List<QuotaClaimEvent> events) {
        if (events.isEmpty()) return;
        Long id = events.get(0).getPackageId();
        int units = 0;
        List<Object> args = new ArrayList<>(events.size() * 4);
        for (QuotaClaimEvent e : events) {
            if (!id.equals(e.getPackageId()) || e.getQuantity() <= 0) {
                throw new IllegalArgumentException("Invalid quota batch");
            }
            units = Math.addExact(units, e.getQuantity());
            Collections.addAll(args, e.getOrderNo(), id, e.getTenantId(), e.getQuantity());
        }
        // Detect redelivery even if the previous commit consumed the last unit.
        String values = String.join(",", Collections.nCopies(events.size(), "(?,?,?,?,'CONFIRMED')"));
        jdbc.update("INSERT INTO quota_claim_order (order_no,package_id,tenant_id,quantity,status) VALUES "
                + values, args.toArray());
        int changed = jdbc.update("""
                UPDATE quota_package SET available_stock = available_stock - ?, version = version + ?
                WHERE id = ? AND available_stock >= ?
                """, units, events.size(), id, units);
        if (changed != 1) {
            throw new IllegalStateException("Insufficient database stock for package " + id);
        }
    }
}
