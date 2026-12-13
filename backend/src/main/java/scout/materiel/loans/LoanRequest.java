package scout.materiel.loans;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** Demande de matériel : son statut n'est pas stocké, il est déduit des lignes. */
public class LoanRequest {
    public long id;
    public long requesterId;
    public String requesterName;
    public String requesterEmail;
    public String createdAt;
    /** Nom donné par l'invité (vide pour les anciennes demandes). */
    public String name;
    /** Période AAAA-MM-JJ, incluse (null pour les anciennes demandes). */
    public String startDate;
    public String endDate;
    /** Informations complémentaires de l'invité (vide s'il n'a rien écrit). */
    public String message;
    /** Validation par l'admin (null : à valider, la demande est dans l'onglet À traiter). */
    public String validatedAt;

    /** Période de la demande, ou null pour une ancienne demande sans dates. */
    public Period period() {
        return Period.of(startDate, endDate);
    }
    public List<Line> lines = new ArrayList<>();

    /** Statut déduit : en attente > à valider (réservée, pas encore validée) > réservée > annulée (tout annulé) > terminée. */
    public String getStatus() {
        Set<LineStatus> statuses = lines.stream().map(l -> l.status).collect(Collectors.toSet());
        if (statuses.contains(LineStatus.PENDING)) {
            return "en_attente";
        }
        if (statuses.contains(LineStatus.RESERVED)) {
            return validatedAt == null ? "a_valider" : "reservee";
        }
        if (statuses.equals(Set.of(LineStatus.CANCELLED))) {
            return "annulee";
        }
        return "terminee";
    }

    public static class Line {
        public long id;
        public long itemId;
        public String itemName;
        /** Commentaire de l'objet (« H9 D21 3L »), affiché après son nom ; vide s'il n'y en a pas. */
        public String itemComment;
        public String itemReference;
        public String itemLocation;
        public int quantity;
        public LineStatus status;
        public String adminComment;
        public String reservedAt;
        public String returnedAt;
        /** Pour l'admin : disponible actuel et quantité totale de l'objet. */
        public Integer itemAvailable;
        public Integer itemQuantity;
    }
}
