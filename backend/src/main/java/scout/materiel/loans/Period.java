package scout.materiel.loans;

import java.sql.SQLException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Optional;
import scout.materiel.db.Tx;

/** Période d'une demande : du premier au dernier jour, inclus (dates AAAA-MM-JJ). */
public final class Period {
    private static final DateTimeFormatter FR = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    public final LocalDate start;
    public final LocalDate end;

    public Period(LocalDate start, LocalDate end) {
        this.start = start;
        this.end = end;
    }

    /** Aujourd'hui seulement : ce qui est sorti en ce moment (vue de l'admin sans demande en cours). */
    public static Period today() {
        LocalDate now = LocalDate.now();
        return new Period(now, now);
    }

    /** Période enregistrée (null si l'une des dates manque : anciennes demandes sans dates). */
    public static Period of(String start, String end) {
        if (start == null || end == null || start.isEmpty() || end.isEmpty()) {
            return null;
        }
        return new Period(LocalDate.parse(start), LocalDate.parse(end));
    }

    /** Période de la demande en préparation de l'utilisateur (celle de son panier). */
    public static Optional<Period> draftOf(Tx tx, long userId) throws SQLException {
        return tx.one("SELECT start_date, end_date FROM cart_drafts WHERE user_id = ?",
                rs -> of(rs.getString(1), rs.getString(2)), userId);
    }

    /** Lit une date saisie ; null si vide ou invalide. */
    static LocalDate parse(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(value.trim());
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    public String startIso() {
        return start.toString();
    }

    public String endIso() {
        return end.toString();
    }

    /** « du 12/07/2026 au 20/07/2026 », ou « le 12/07/2026 » sur un seul jour. */
    public String label() {
        return start.equals(end) ? "le " + start.format(FR) : "du " + start.format(FR) + " au " + end.format(FR);
    }
}
