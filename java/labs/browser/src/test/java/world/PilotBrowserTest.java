package world;

import com.microsoft.playwright.*;
import com.microsoft.playwright.options.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class PilotBrowserTest {
    private static final String SITE="http://127.0.0.1:18014";
    private static final String INVITES=SITE+"/api/admin/invitations";

    @Test void registrarCanWithdrawAndIssueAnInvitationAndAnInvitedResidentCanJoin() throws Exception {
        String password=Objects.requireNonNull(System.getenv("WORLD_LAB_REGISTRAR"));
        try (var pw=Playwright.create(); var browser=BrowserAcceptanceTest.edge(pw)) {
            var p=browser.newPage(new Browser.NewPageOptions().setViewportSize(375,812));
            p.setDefaultTimeout(12000);
            p.navigate(SITE);
            p.waitForSelector("#gallery-mode[data-pilot=true]");
            p.waitForFunction("!busy");
            assertFalse(p.content().contains("gallery-ops"));
            p.click("#session");
            assertFalse(p.isVisible("[data-demos]"));
            p.fill("#login-form [name=username]","keeper");
            p.fill("#login-form [name=password]",password);
            p.click("#login-form .primary");
            p.waitForSelector("#manage-invites");
            p.waitForFunction("!busy");
            p.click("#manage-invites");
            p.click("#issue-invite");
            p.waitForSelector("#pending-invites button");
            String revoked=p.textContent("#new-invite code");
            assertTrue(revoked.matches("[0-9a-f]{32}"));
            assertEquals(true,p.evaluate("document.querySelector('#invites').scrollWidth<=document.querySelector('#invites').clientWidth"));
            p.click("#pending-invites button");
            p.waitForSelector("#issue-invite:visible");
            p.waitForFunction("!busy");
            assertEquals("[]",p.request().get(INVITES).text());
            p.click("#issue-invite");
            p.waitForSelector("#pending-invites button");
            String code=p.textContent("#new-invite code");
            assertFalse(p.request().get(INVITES).text().contains(code));
            p.click("#invites .close");
            p.waitForFunction("!document.querySelector('#new-invite code').textContent");
            p.click("#manage-invites");
            p.waitForSelector("#pending-invites button");
            assertFalse(p.content().contains(code));
            var guest=browser.newPage();
            guest.setDefaultTimeout(12000);
            guest.navigate(SITE);
            guest.waitForSelector("#gallery-mode[data-pilot=true]");
            assertEquals(401,guest.request().get(INVITES).status());
            guest.waitForFunction("!busy");
            guest.click("#session");
            guest.click("#login-form [data-join]");
            guest.fill("#login-form [name=username]","river");
            guest.fill("#login-form [name=password]",password+"-river");
            guest.fill("#login-form [name=confirmation]",password+"-river");
            guest.fill("#login-form [name=invitation]",revoked);
            guest.click("#login-form .primary");
            guest.waitForSelector("#login-form [role=alert]:has-text('无效')");
            guest.fill("#login-form [name=invitation]",code);
            guest.click("#login-form .primary");
            guest.waitForSelector("#identity:text-is('river')");
            guest.waitForFunction("!busy");
            assertFalse(guest.isVisible("#manage-invites"));
            assertEquals(403,guest.request().post(INVITES,RequestOptions.create().setHeader("X-World-Client","java-mvp")).status());
            p.click("#refresh-invites");
            p.waitForSelector("#pending-invites:has-text('暂无')");
            assertTrue(p.context().cookies(SITE).stream().anyMatch(c -> c.name.equals("WORLD_PILOT_SESSION")));
            System.out.println("PASS pilot Edge: 375px, invitation shown once, revoke, register, member and guest boundaries");
            p.click("#invites .close");
            var work=FormData.create().set("title","试展月台").set("destination","public")
                .set("requestId",UUID.randomUUID().toString()).set("image",new FilePayload("moon.png","image/png",Drawings.moon()));
            assertTrue(guest.request().post(SITE+"/api/contributions",RequestOptions.create()
                .setHeader("X-World-Client","java-mvp").setMultipart(work)).ok());
            guest.click("[data-room=public]");
            guest.click("#works .report-work");
            guest.selectOption("#report-dialog select","OTHER");
            guest.click("#report-dialog .primary");
            guest.waitForSelector(".report-work:text-is('查看举报')");
            p.click("#report-inbox");
            p.click(".resolve");
            p.fill("#decision-dialog textarea","内测馆暂停展示");
            p.click("#decision-dialog .primary");
            p.waitForSelector(".reply:has-text('内测馆暂停展示')");
            guest.click(".report-work");
            guest.waitForSelector(".reply:has-text('内测馆暂停展示')");
            assertEquals("[]",guest.request().get(SITE+"/api/holdings").text());
            System.out.println("PASS independent registrar decision and resident receipt");
        }
    }
}
