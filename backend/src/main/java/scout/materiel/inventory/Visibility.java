package scout.materiel.inventory;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import scout.materiel.accounts.Roles;
import scout.materiel.accounts.User;
import scout.materiel.db.Tx;
import scout.materiel.loans.Availability;
import scout.materiel.loans.Period;

/**
 * Ce que chaque rôle voit de l'inventaire — seule source de vérité.
 *
 * Admin : tous les objets actifs. Invité : seulement les objets dont il reste au moins
 * un exemplaire non réservé sur les dates de sa demande en préparation (les consommables
 * restent visibles) ; sans demande en préparation, tout le matériel actif.
 */
public final class Visibility {
    private Visibility() {
    }

    /**
     * Ajoute reservable, reserved, available sur la période (et pending pour l'admin) ; retire aux
     * invités référence et remarque. period null : rien n'est réservé (aucune date choisie).
     */
    public static List<Item> annotate(Tx tx, List<Item> items, CategoryTree tree, boolean admin, Period period) throws SQLException {
        List<Long> ids = items.stream().map(i -> i.id).collect(Collectors.toList());
        Map<Long, Integer> reserved = Availability.reservedQuantities(tx, ids, period);
        Map<Long, Integer> pending = admin ? Availability.pendingQuantities(tx, ids) : Map.of();
        for (Item item : items) {
            item.reservable = !(item.isConsumable || tree.isConsumable(item.categoryId));
            item.reserved = reserved.getOrDefault(item.id, 0);
            item.available = Math.max(item.quantity - item.reserved, 0);
            item.categoryPath = tree.path(item.categoryId);
            if (admin) {
                item.pending = pending.getOrDefault(item.id, 0);
            } else {
                // Référence (identifiant de l'article) et remarque : réservées à l'admin
                item.reference = null;
                item.remark = null;
            }
        }
        return items;
    }

    /**
     * Objets visibles par l'utilisateur, annotés avec leur disponibilité.
     * categoryIds / itemIds restreignent la recherche (null = pas de restriction).
     */
    public static List<Item> visibleItems(Tx tx, User user, CategoryTree tree, Collection<Long> categoryIds, Collection<Long> itemIds)
            throws SQLException {
        StringBuilder sql = new StringBuilder("SELECT * FROM items WHERE is_active = 1");
        List<Object> params = new ArrayList<>();
        if (categoryIds != null) {
            sql.append(" AND category_id IN (").append(Tx.placeholders(categoryIds)).append(")");
            params.add(categoryIds);
        }
        if (itemIds != null) {
            sql.append(" AND id IN (").append(Tx.placeholders(itemIds)).append(")");
            params.add(itemIds);
        }
        sql.append(" ORDER BY name COLLATE NOCASE");
        boolean admin = Roles.isAdmin(user);
        List<Item> items = annotate(tx, tx.list(sql.toString(), Item::map, params.toArray()), tree, admin, periodFor(tx, user));
        if (admin) {
            return items;
        }
        return items.stream().filter(i -> !i.reservable || i.available > 0).collect(Collectors.toList());
    }

    /**
     * Période sur laquelle l'utilisateur voit la disponibilité : celle de sa demande en préparation ;
     * sinon aujourd'hui pour l'admin, et aucune pour l'invité (il voit tout, sans pouvoir réserver).
     */
    public static Period periodFor(Tx tx, User user) throws SQLException {
        Optional<Period> draft = Period.draftOf(tx, user.id);
        if (draft.isPresent()) {
            return draft.get();
        }
        return Roles.isAdmin(user) ? Period.today() : null;
    }
}
