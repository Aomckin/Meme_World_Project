package world;

import com.microsoft.playwright.*;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Self-signed loopback certificate only in verify-pilot's disposable copy. */
class PilotHttpsTest {
    private static final String SITE="https://127.0.0.1:18014";
    @Test void invitedEntryRequiresLoginBeforeServingTheGallery() {
        String password=Objects.requireNonNull(System.getenv("WORLD_LAB_REGISTRAR"));
        try (var pw=Playwright.create(); var browser=BrowserAcceptanceTest.edge(pw)) {
            var options=new Browser.NewPageOptions().setIgnoreHTTPSErrors(true).setViewportSize(375,812);
            var staff=browser.newPage(options);
            staff.setDefaultTimeout(12000);
            staff.navigate(SITE);
            assertTrue(staff.isVisible("#login-form"));
            assertFalse(staff.isVisible("#works"));
            assertEquals(true,staff.evaluate("document.documentElement.scrollWidth<=innerWidth"));
            assertEquals(401,staff.request().get(SITE+"/api/holdings").status());
            assertEquals(401,staff.request().get(SITE+"/media/1/original").status());
            for (String path : java.util.List.of("/api/lobby","/api/lobby/surprise","/api/holdings/1/history","/api/museums/river/desk")) {
                assertEquals(401,staff.request().get(SITE+path).status());
            }
            staff.fill("[name=username]","keeper");
            staff.fill("[name=password]",password);
            staff.click("#login-form .primary");
            staff.waitForSelector("[data-room=admin]");
            staff.waitForFunction("!busy");
            staff.click("[data-room=admin]");
            staff.waitForSelector("#manage-invites");
            staff.waitForFunction("!busy");
            assertTrue(staff.context().cookies(SITE).stream().anyMatch(c -> c.name.equals("WORLD_PILOT_SESSION") && c.secure && c.httpOnly));
            assertEquals(200,staff.request().get(SITE+"/api/holdings").status());
            assertEquals(403,staff.request().get(SITE+"/api/curation/grant").status());
            staff.click("#manage-invites");
            staff.click("#issue-invite");
            staff.waitForSelector("#pending-invites button");
            String code=staff.textContent("#new-invite code");
            // This isolated launcher allows one write per account per minute.
            var limited=staff.request().post(SITE+"/api/admin/invitations",com.microsoft.playwright.options.RequestOptions.create()
                .setHeader("X-World-Client","java-mvp"));
            assertEquals(429,limited.status());
            assertTrue(Integer.parseInt(limited.headers().get("retry-after"))>0);
            staff.waitForFunction("!busy");
            staff.click("#invites .close");
            var invited=browser.newPage(options);
            invited.setDefaultTimeout(12000);
            invited.navigate(SITE+"/index.html?museum=river");
            invited.click("[data-join]");
            invited.fill("[name=username]","lake");
            invited.fill("[name=password]",password+"-lake");
            invited.fill("[name=confirmation]",password+"-lake");
            invited.fill("[name=invitation]",code);
            invited.click("#login-form .primary");
            invited.waitForSelector("#identity:text-is('lake')");
            invited.waitForFunction("!busy");
            assertTrue(invited.url().endsWith("?museum=river"));
            assertFalse(invited.isVisible("#manage-invites"));
            assertFalse(invited.isVisible("#private-links"));
            assertEquals("dusk",invited.getAttribute(".exhibition-heading","data-theme"));
            assertEquals("[]",invited.request().get(SITE+"/api/feedback").text());
            invited.click(".museum-shows a:has-text('查看展墙')");
            invited.waitForSelector("#exhibition-title:text-is('入夜')");
            invited.waitForFunction("!busy");
            invited.click("#wall button.collect");
            invited.waitForSelector("#wall .collect:text-is('已收藏')");
            invited.click("#identity");
            invited.waitForSelector("#next-visit:text-is('开始布展')");
            invited.waitForFunction("!busy");
            System.out.println("PASS HTTPS invitation preserves another resident's museum link, wall collection and own guide");
            invited.click("#session");
            invited.waitForSelector("#login-form:visible");
            assertEquals(401,invited.request().get(SITE+"/api/holdings").status());
            System.out.println("PASS HTTPS loopback Edge: entry, secure cookie, registrar, invitation, signup, logout and access boundaries");
        }
    }
}
