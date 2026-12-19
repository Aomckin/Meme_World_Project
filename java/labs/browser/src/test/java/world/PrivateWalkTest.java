package world;

import com.microsoft.playwright.*;
import com.microsoft.playwright.options.ReducedMotion;
import com.microsoft.playwright.options.RequestOptions;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import static org.junit.jupiter.api.Assertions.*;
import static world.BrowserAcceptanceTest.*;

/** Never takes screenshots, traces or exports browser state. Opt-in only. */
@EnabledIfEnvironmentVariable(named="WORLD_STUDY_TICKET", matches="[0-9a-f]{64}")
class PrivateWalkTest {
    @Test void walkAllRooms() {
        try (var pw = Playwright.create(); var browser = edge(pw)) {
            Page p = browser.newPage(new Browser.NewPageOptions().setViewportSize(1440,900).setReducedMotion(ReducedMotion.REDUCE));
            Page outsider = browser.newPage();
            String ticket = System.getenv("WORLD_STUDY_TICKET");
            var errors = new ArrayList<String>();
            p.onPageError(errors::add);
            // A second style can reuse a decoded Image without a second network response.
            // Observe successful Image loads in the renderer, including in-memory reuse.
            p.addInitScript("""
                window.previewLoads = new Set();
                const NativeImage = window.Image;
                window.Image = class extends NativeImage {
                    constructor(...args) {
                        super(...args);
                        this.addEventListener('load', () => {
                            if (this.src.endsWith('/thumbnail')) previewLoads.add(this.src);
                        });
                    }
                };
                """);
            String route = ORIGIN+"/walk.html?study";
            String holdings = outsider.request().get(ORIGIN+"/api/holdings").text();
            assertEquals(404, p.request().get(ORIGIN + "/study/pieces").status());
            p.navigate(ORIGIN+"/walk.html");
            // Navigate from this origin, keeping the grant out of assertion and navigation logs.
            p.evaluate("value => { location.replace('/walk.html?study#ticket=' + value); }", ticket);
            p.waitForSelector("canvas.free-view[data-loaded='30']");
            assertFalse(p.url().contains("ticket"));
            assertEquals(7, p.locator("#rooms button").count());
            assertTrue(p.url().startsWith(route));
            assertEquals(404, outsider.request().post(ORIGIN+"/study/unlock", RequestOptions.create()
                .setHeader("X-World-Client", "java-mvp").setData(Map.of("ticket",ticket))).status());
            for (var path : List.of("/study/pieces", "/study/1/thumbnail", "/study/1/original")) {
                assertEquals(404, outsider.request().get(ORIGIN + path).status());
            }
            assertEquals(404, p.request().get(ORIGIN + "/study/201/original").status());
            assertEquals(0, ((Number)p.evaluate("performance.getEntriesByType('resource').filter(e=>e.name.endsWith('/original')).length")).intValue());
            var full = p.waitForResponse(r -> r.url().endsWith("/original"), () -> p.mouse().click(1008,464));
            assertTrue(full.ok());
            assertTrue(full.headers().get("cache-control").contains("no-store"));
            p.waitForSelector("#closeup:not([hidden])");
            p.keyboard().press("ArrowRight");
            p.keyboard().press("Escape");
            p.click("#arrange");
            p.locator("#move-speed").press("ArrowRight");
            assertEquals("105", p.locator("#move-speed").inputValue());
            p.click("#tuning-reset");
            p.click("[data-close]");
            for (String style : List.of("atrium", "heritage")) {
                p.click("button[data-style="+style+"]");
                for (int room=1;room<=7;room++) {
                    int count = room==7 ? 20 : 30;
                    String sel = "#room[data-style='"+style+"'][data-room='"+room+"'] canvas.free-view[data-loaded='"+count+"']";
                    p.waitForSelector(sel);
                    assertNull(p.locator(sel).getAttribute("data-missing"));
                    assertEquals(String.valueOf(count),p.locator(sel).getAttribute("data-count"));
                    p.click("#next");
                }
                p.waitForSelector("#room[data-room='1'] canvas.free-view[data-loaded='30']");
                assertEquals(200,p.evaluate("previewLoads.size"),style);
                p.evaluate("previewLoads.clear()");
            }
            p.setViewportSize(390,844);
            p.click("button[data-style=atrium]");
            p.waitForSelector("#room[data-style=atrium] canvas.free-view[data-loaded='30']");
            assertEquals(true,p.evaluate("document.documentElement.scrollWidth<=innerWidth"));
            p.click(".walk-identity a");
            p.waitForSelector("#study-link:visible");
            p.click("#study-link");
            p.waitForSelector("canvas.free-view[data-loaded='30']");
            // Decode every original through the private media endpoint, without retaining images or exporting paths.
            assertEquals(200, p.evaluate("""
                async () => {
                    const entries = await (await fetch('/study/pieces')).json();
                    const digests = new Set();
                    for (const entry of entries) {
                        const r = await fetch(`/study/${entry.id}/original`);
                        if (!r.ok || !r.headers.get('cache-control')?.includes('no-store')) throw Error('Private media unavailable');
                        const file = await r.blob();
                        const image = await createImageBitmap(file, {imageOrientation:'none'});
                        const {width:w, height:h} = image;
                        image.close();
                        if (w!==entry.width || h!==entry.height || Math.max(w,h)>3*Math.min(w,h)) throw Error('Bad dimensions');
                        const digest = await crypto.subtle.digest('SHA-256', await file.arrayBuffer());
                        digests.add(new Uint8Array(digest).join(','));
                    }
                    return digests.size;
                }
                """));
            assertEquals(holdings, outsider.request().get(ORIGIN+"/api/holdings").text());
            var login = RequestOptions.create().setHeader("X-World-Client","java-mvp")
                .setData(Map.of("username","visitor","password","gallery-b"));
            assertTrue(p.request().post(ORIGIN+"/api/login",login).ok());
            assertEquals(404,p.request().get(ORIGIN+"/study/1/original").status());
            assertEquals(404,p.request().get(ORIGIN+"/study/1/thumbnail").status());
            assertTrue(errors.isEmpty(), errors.toString());
            System.out.println("PASS Private: 200 previews in each 3D style, 7+7 rooms, full detail, desktop + narrow, one-use session grant.");
        }
    }
}
