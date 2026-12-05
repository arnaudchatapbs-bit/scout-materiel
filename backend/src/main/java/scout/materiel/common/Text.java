package scout.materiel.common;

import java.text.Normalizer;

public final class Text {
    private Text() {
    }

    /** Minuscules, sans accents ni espaces superflus — pour comparer ou rechercher des libellés. */
    public static String normalize(String value) {
        if (value == null) {
            return "";
        }
        String ascii = Normalizer.normalize(value, Normalizer.Form.NFKD).replaceAll("[^\\p{ASCII}]", "");
        return ascii.toLowerCase().trim().replaceAll("\\s+", " ");
    }

    /** « 3 disponibles », « 1 disponible ». */
    public static String plural(long n, String word) {
        return n + " " + word + (n > 1 ? "s" : "");
    }

    /**
     * Précision affichée après le nom d'un objet : son commentaire (« H9 D21 3L »), sinon son
     * numéro (« n°23 »), pour distinguer des objets de même nom. Même règle que itemDetail côté front.
     */
    public static String itemDetail(String comment, long id) {
        String text = orEmpty(comment);
        return text.isEmpty() ? "n°" + id : text;
    }

    public static String orEmpty(String value) {
        return value == null ? "" : value.trim();
    }
}
