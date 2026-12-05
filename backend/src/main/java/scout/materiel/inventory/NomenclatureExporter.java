package scout.materiel.inventory;

import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import org.dhatim.fastexcel.Workbook;
import org.dhatim.fastexcel.Worksheet;
import scout.materiel.db.Database;

/**
 * Export du matériel en Excel, au format de la nomenclature (onglet « Nomenclature », mêmes
 * colonnes) : le fichier peut être modifié puis réimporté par NomenclatureImporter.
 * Les colonnes « Consommable » et « Actif » sont informatives (ignorées à l'import).
 */
public class NomenclatureExporter {
    static final String[] HEADERS = {"Famille", "Sous-catégorie 1", "Sous-catégorie 2", "Sous-catégorie 3",
        "Objet", "Référence", "Quantité", "Localisation", "Commentaire", "Remarque", "Consommable", "Actif"};
    private static final int LEVELS = 4;

    private final Database db;

    public NomenclatureExporter(Database db) {
        this.db = db;
    }

    private static final class Line {
        List<String> path;
        Item item;
        boolean consumable;
    }

    public void write(OutputStream out) throws IOException {
        List<Line> lines = db.read(tx -> {
            CategoryTree tree = CategoryTree.load(tx);
            List<Line> result = new ArrayList<>();
            for (Item item : tx.list("SELECT * FROM items", Item::map)) {
                Line line = new Line();
                line.item = item;
                line.path = tree.ancestors(item.categoryId).stream().map(c -> c.name).collect(Collectors.toList());
                line.consumable = item.isConsumable || tree.isConsumable(item.categoryId);
                result.add(line);
            }
            return result;
        });
        lines.sort(Comparator.comparing((Line l) -> String.join("\u0000", l.path).toLowerCase())
                .thenComparing(l -> l.item.name.toLowerCase()));

        Workbook workbook = new Workbook(out, "Scout Materiel", "1.0");
        Worksheet sheet = workbook.newWorksheet("Nomenclature");
        for (int c = 0; c < HEADERS.length; c++) {
            sheet.value(0, c, HEADERS[c]);
        }
        sheet.range(0, 0, 0, HEADERS.length - 1).style().bold().fillColor("D9EAD3").set();
        sheet.freezePane(0, 1);
        int r = 1;
        for (Line line : lines) {
            List<String> levels = levels(line.path);
            for (int c = 0; c < LEVELS; c++) {
                sheet.value(r, c, levels.get(c));
            }
            Item item = line.item;
            sheet.value(r, 4, item.name);
            sheet.value(r, 5, item.reference == null ? "" : item.reference);
            sheet.value(r, 6, item.quantity);
            sheet.value(r, 7, item.location);
            sheet.value(r, 8, item.comment);
            sheet.value(r, 9, item.remark);
            sheet.value(r, 10, line.consumable ? "Oui" : "Non");
            sheet.value(r, 11, item.active ? "Oui" : "Non");
            r++;
        }
        int[] widths = {18, 20, 20, 20, 32, 12, 9, 18, 30, 30, 12, 7};
        for (int c = 0; c < widths.length; c++) {
            sheet.width(c, widths[c]);
        }
        workbook.finish();
    }

    /** Chemin ramené aux 4 colonnes de la nomenclature (les niveaux plus profonds sont regroupés). */
    static List<String> levels(List<String> path) {
        List<String> levels = new ArrayList<>(path.subList(0, Math.min(path.size(), LEVELS)));
        if (path.size() > LEVELS) {
            levels.set(LEVELS - 1, String.join(" / ", path.subList(LEVELS - 1, path.size())));
        }
        while (levels.size() < LEVELS) {
            levels.add("");
        }
        return levels;
    }
}
