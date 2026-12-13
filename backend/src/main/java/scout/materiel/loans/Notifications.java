package scout.materiel.loans;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import scout.materiel.Config;
import scout.materiel.accounts.AccountService;
import scout.materiel.accounts.Roles;
import scout.materiel.common.ApiError;
import scout.materiel.common.Settings;
import scout.materiel.mail.Mailer;

/**
 * E-mails liés aux demandes. À appeler après l'enregistrement : une panne SMTP ne doit jamais
 * empêcher une demande d'être enregistrée. Chaque méthode renvoie true si tous les mails sont partis.
 *
 * Aucun mail à l'invité pour les décisions de l'admin : il consulte « Mes demandes ».
 */
public class Notifications {
    private final Config config;
    private final Mailer mailer;
    private final AccountService accounts;
    private final Settings settings;

    public Notifications(Config config, Mailer mailer, AccountService accounts, Settings settings) {
        this.config = config;
        this.mailer = mailer;
        this.accounts = accounts;
        this.settings = settings;
    }

    /**
     * Adresses saisies dans Gestion › Réglages, sinon ADMIN_EMAILS du .env, sinon les e-mails
     * des comptes administrateurs actifs.
     */
    public List<String> adminRecipients() {
        List<String> configured = splitEmails(settings.get(Settings.NOTIFICATION_EMAILS));
        if (!configured.isEmpty()) {
            return configured;
        }
        if (!config.adminEmails.isEmpty()) {
            return config.adminEmails;
        }
        return accounts.listUsers().stream().filter(Roles::isAdmin).map(u -> u.email)
                .filter(e -> !e.isEmpty()).collect(Collectors.toList());
    }

    /** Pour l'écran de réglage : adresses saisies, destinataires effectifs et leur origine. */
    public Map<String, Object> recipientsSettings() {
        Map<String, Object> view = new HashMap<>();
        String emails = settings.get(Settings.NOTIFICATION_EMAILS);
        view.put("emails", emails);
        view.put("recipients", adminRecipients());
        view.put("source", !emails.isEmpty() ? "reglage" : !config.adminEmails.isEmpty() ? "env" : "comptes");
        return view;
    }

    /** Enregistre les adresses (séparées par des virgules) ; vide = retour au comportement par défaut. */
    public Map<String, Object> saveRecipients(String text) {
        List<String> emails = splitEmails(text);
        List<String> invalid = emails.stream().filter(e -> !AccountService.EMAIL.matcher(e).matches()).collect(Collectors.toList());
        if (!invalid.isEmpty()) {
            throw ApiError.invalid((invalid.size() > 1 ? "Adresses e-mail invalides : " : "Adresse e-mail invalide : ")
                    + String.join(", ", invalid));
        }
        // Doublons retirés sans tenir compte de la casse, ordre de saisie conservé
        Map<String, String> unique = new LinkedHashMap<>();
        emails.forEach(e -> unique.putIfAbsent(e.toLowerCase(), e));
        settings.set(Settings.NOTIFICATION_EMAILS, String.join(", ", unique.values()));
        return recipientsSettings();
    }

    /** Virgules (ou points-virgules, espaces, retours à la ligne) comme séparateurs. */
    static List<String> splitEmails(String text) {
        List<String> emails = new ArrayList<>();
        for (String part : (text == null ? "" : text).split("[,;\\s]+")) {
            if (!part.isEmpty()) {
                emails.add(part);
            }
        }
        return emails;
    }

    /** Nouvelle demande (articles déjà réservés pour ses dates) : mail à l'admin et confirmation à l'invité. */
    public boolean newRequest(LoanRequest request) {
        boolean toAdmin = mailer.send(
                "Nouvelle demande de matériel n°" + request.id + " — " + request.requesterName,
                "Bonjour,\n\n" + request.requesterName + " (" + request.requesterEmail + ") vient de réserver du matériel, demande"
                        + description(request) + " :\n\n" + linesText(request.lines, true, true)
                        + "\nLes articles sont bloqués pour ces dates. Pour valider ou annuler la réservation :\n"
                        + config.siteUrl + "/gestion/demandes/" + request.id
                        + extraInformation(request)
                        + "\n\n— Scout Matériel\n",
                adminRecipients());
        String firstName = accounts.findUser(request.requesterId).map(u -> u.firstName.isEmpty() ? u.username : u.firstName)
                .orElse(request.requesterName);
        boolean toGuest = mailer.send(
                "Votre demande de matériel n°" + request.id + " est enregistrée",
                "Bonjour " + firstName + ",\n\nVotre demande de matériel" + description(request)
                        + " est enregistrée. Ces articles vous sont réservés :\n\n"
                        + linesText(request.lines, false, false)
                        + "\nL'administrateur va valider votre demande. Vous pouvez la suivre, ou l'annuler, ici :\n"
                        + config.siteUrl + "/demandes/" + request.id + "\n\n— Scout Matériel\n",
                request.requesterEmail == null || request.requesterEmail.isEmpty() ? List.of() : List.of(request.requesterEmail));
        return toAdmin && toGuest;
    }

    /** Informations complémentaires de l'invité, en fin de mail à l'admin (rien s'il n'a rien écrit). */
    private static String extraInformation(LoanRequest request) {
        if (request.message == null || request.message.isEmpty()) {
            return "";
        }
        return "\n\nInformations complémentaires de " + request.requesterName + " :\n" + request.message;
    }

    /** « n°12 « Camp d'été » du 12/07/2026 au 20/07/2026 » */
    private static String description(LoanRequest request) {
        StringBuilder text = new StringBuilder(" n°").append(request.id);
        if (request.name != null && !request.name.isEmpty()) {
            text.append(" « ").append(request.name).append(" »");
        }
        Period period = request.period();
        if (period != null) {
            text.append(' ').append(period.label());
        }
        return text.toString();
    }

    /** L'invité a annulé des articles : mail à l'admin. */
    public boolean cancelled(LoanRequest request, List<LoanRequest.Line> cancelledLines) {
        return mailer.send(
                "Demande n°" + request.id + " annulée par " + request.requesterName,
                "Bonjour,\n\n" + request.requesterName + " a annulé les articles suivants de la demande" + description(request) + " :\n\n"
                        + linesText(cancelledLines, true, false)
                        + "\nDétail de la demande :\n" + config.siteUrl + "/gestion/demandes/" + request.id + "\n\n— Scout Matériel\n",
                adminRecipients());
    }

    /** withReference : uniquement dans les mails à l'admin (les invités ne voient pas les références). */
    private static String linesText(List<LoanRequest.Line> lines, boolean withReference, boolean withLocation) {
        StringBuilder text = new StringBuilder();
        for (LoanRequest.Line line : lines) {
            text.append("- ").append(line.itemName);
            if (!line.itemComment.isEmpty()) {
                text.append(" · ").append(line.itemComment);
            }
            if (withReference && line.itemReference != null) {
                text.append(" [").append(line.itemReference).append("]");
            }
            text.append(" × ").append(line.quantity);
            if (withLocation && line.itemLocation != null && !line.itemLocation.isEmpty()) {
                text.append(" — ").append(line.itemLocation);
            }
            text.append("\n");
        }
        return text.toString();
    }
}
