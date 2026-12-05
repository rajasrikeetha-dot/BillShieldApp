import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/** Sends emails through Brevo's web service (fast, works on Render). */
public class Mailer {

    static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    /** Returns null when the email was sent, or a short problem text. */
    static String send(String to, String subject, String html) {
        String key = System.getenv("BREVO_API_KEY");
        String from = System.getenv("SENDER_EMAIL");
        if (key == null || key.isBlank() || from == null || from.isBlank())
            return "Email is not set up yet (BREVO_API_KEY and SENDER_EMAIL are missing).";
        try {
            String body = "{\"sender\":{\"name\":\"Bill Shield\",\"email\":" + Util.quote(from) + "},"
                    + "\"to\":[{\"email\":" + Util.quote(to) + "}],"
                    + "\"subject\":" + Util.quote(subject) + ","
                    + "\"htmlContent\":" + Util.quote(html) + "}";
            HttpRequest req = HttpRequest.newBuilder(URI.create("https://api.brevo.com/v3/smtp/email"))
                    .timeout(Duration.ofSeconds(10))
                    .header("api-key", key)
                    .header("content-type", "application/json")
                    .header("accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();
            HttpResponse<String> r = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() / 100 == 2) return null;
            return "Email service answered " + r.statusCode() + ": " + r.body();
        } catch (Exception e) {
            return "Email failed: " + e.getClass().getSimpleName();
        }
    }

    static String resetSubject() {
        return "Your Bill Shield password reset code";
    }

    static String resetHtml(String name, String code) {
        return "<div style=\"background:#eef3ff;padding:24px 12px;font-family:Arial,Helvetica,sans-serif\">"
             + "<div style=\"max-width:440px;margin:0 auto;background:#ffffff;border-radius:18px;padding:28px;text-align:center\">"
             + "<div style=\"font-size:24px;font-weight:800;color:#0b1b4d\">Bill<span style=\"color:#2563eb\">Shield</span></div>"
             + "<p style=\"color:#334155;font-size:16px;margin:22px 0 6px\">Hi " + escape(name) + ",</p>"
             + "<p style=\"color:#64748b;font-size:14px;margin:0 0 18px\">Use this code to reset your password. It works for 10 minutes.</p>"
             + "<div style=\"font-size:36px;font-weight:800;letter-spacing:10px;color:#0b1b4d;background:#f1f5ff;border-radius:14px;padding:16px 0\">" + escape(code) + "</div>"
             + "<p style=\"color:#94a3b8;font-size:12px;margin:20px 0 0\">If you did not ask for this, you can ignore this email. Your password will not change.</p>"
             + "</div></div>";
    }

    static String escape(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}