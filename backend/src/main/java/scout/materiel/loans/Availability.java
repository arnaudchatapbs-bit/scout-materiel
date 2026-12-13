package scout.materiel.loans;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import scout.materiel.db.Tx;

/**
 * Disponible sur une période = quantité totale − lignes « réservée » des demandes dont les dates
 * chevauchent cette période. Les lignes en attente et les demandes sans dates (anciennes) ne
 * bloquent rien. Sans période (invité qui n'a pas encore créé sa demande), rien n'est bloqué.
 */
public final class Availability {
    private Availability() {
    }

    /** {objet: quantité réservée sur la période} ; vide si period est null. */
    public static Map<Long, Integer> reservedQuantities(Tx tx, Collection<Long> itemIds, Period period) throws SQLException {
        Map<Long, Integer> totals = new HashMap<>();
        if (period == null || itemIds != null && itemIds.isEmpty()) {
            return totals;
        }
        // Chevauchement de deux périodes incluses : début ≤ fin de l'autre et fin ≥ début de l'autre
        StringBuilder sql = new StringBuilder("SELECT l.item_id, SUM(l.quantity) FROM request_lines l"
                + " JOIN requests r ON r.id = l.request_id"
                + " WHERE l.status = ? AND r.start_date IS NOT NULL AND r.start_date <= ? AND r.end_date >= ?");
        List<Object> params = new ArrayList<>(List.of(LineStatus.RESERVED.code, period.endIso(), period.startIso()));
        if (itemIds != null) {
            sql.append(" AND l.item_id IN (").append(Tx.placeholders(itemIds)).append(")");
            params.add(itemIds);
        }
        sql.append(" GROUP BY l.item_id");
        for (long[] row : tx.list(sql.toString(), rs -> new long[]{rs.getLong(1), rs.getLong(2)}, params.toArray())) {
            totals.put(row[0], (int) row[1]);
        }
        return totals;
    }

    /** {objet: quantité demandée en attente} — indicatif, pour l'admin (toutes dates). */
    public static Map<Long, Integer> pendingQuantities(Tx tx, Collection<Long> itemIds) throws SQLException {
        Map<Long, Integer> totals = new HashMap<>();
        if (itemIds != null && itemIds.isEmpty()) {
            return totals;
        }
        String sql = "SELECT item_id, SUM(quantity) FROM request_lines WHERE status = ?"
                + (itemIds == null ? "" : " AND item_id IN (" + Tx.placeholders(itemIds) + ")")
                + " GROUP BY item_id";
        Object[] params = itemIds == null ? new Object[]{LineStatus.PENDING.code} : new Object[]{LineStatus.PENDING.code, itemIds};
        for (long[] row : tx.list(sql, rs -> new long[]{rs.getLong(1), rs.getLong(2)}, params)) {
            totals.put(row[0], (int) row[1]);
        }
        return totals;
    }
}
