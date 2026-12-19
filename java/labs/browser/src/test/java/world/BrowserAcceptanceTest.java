package world;

import com.google.gson.*;
import com.microsoft.playwright.*;
import com.microsoft.playwright.options.*;
import java.nio.file.Path;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class BrowserAcceptanceTest {
    static final String ORIGIN = "http://127.0.0.1:18012";
    private final List<String> errors = new ArrayList<>();
    static Browser edge(Playwright pw) {
        return pw.chromium().launch(new BrowserType.LaunchOptions().setChannel("msedge").setHeadless(true)
            .setArgs(List.of("--enable-unsafe-swiftshader")));
    }
    private Page open(Browser browser, int width) {
        Page p = browser.newPage(new Browser.NewPageOptions().setViewportSize(width,900).setLocale("zh-CN")
            .setReducedMotion(ReducedMotion.REDUCE));
        p.onPageError(errors::add);
        p.setDefaultTimeout(18000);
        p.onDialog(Dialog::accept);
        p.addInitScript("""
            const send = window.fetch;
            window.uploads=[];
            window.fetch = function(input, init) {
                if(input==='/api/contributions') window.uploads.push(init.body.get('requestId'));
                return send.apply(this,arguments);
            };
            """);
        return p;
    }
    private void ready(Page p, int count) {
        p.waitForFunction("n=>!busy && document.querySelectorAll('#works article').length===n",count);
    }
    private Page login(Browser browser, String name, String password) {
        var p = open(browser,1440);
        p.navigate(ORIGIN);
        p.click("#session");
        p.fill("#login-form [name=username]",name);
        p.fill("#login-form [name=password]",password);
        p.click("#login-form .primary");
        p.waitForSelector("#identity:text-is('"+name+"')");
        ready(p,0);
        assertEquals(404,p.request().get(ORIGIN+"/study/1/original").status());
        return p;
    }
    private JsonArray list(Page p,String path) {
        var r=p.request().get(ORIGIN+"/api/"+path);
        assertTrue(r.ok());
        return JsonParser.parseString(r.text()).getAsJsonArray();
    }
    private RequestOptions write() { return RequestOptions.create().setHeader("X-World-Client","java-mvp"); }
    private JsonObject upload(Page p,String title,byte[] data,boolean blocked) {
        Object before=p.evaluate("uploads.length");
        p.click("#contribute");
        p.fill("#upload-form [name=title]",title);
        p.setInputFiles("#upload-form [name=image]",new FilePayload("moon.png","image/png",data));
        p.waitForSelector("#preview:visible");
        p.click("#upload-form .primary");
        assertEquals(before,p.evaluate("uploads.length"));
        p.check("#upload-form [name=consent]");
        var r=p.waitForResponse(ORIGIN+"/api/contributions",()->p.click("#upload-form .primary"));
        assertEquals(((Number)before).intValue()+1,p.evaluate("uploads.length"));
        assertEquals(4,UUID.fromString((String)p.evaluate("uploads.at(-1)")).version());
        assertEquals("java-mvp",r.request().headers().get("x-world-client"));
        if (blocked) {
            assertTrue(r.status()>=400 && r.status()<500);
            p.waitForSelector("#upload-form [role=alert]:visible");
            p.click("#upload-form .close");
            return null;
        }
        assertTrue(r.ok());
        ready(p,1);
        assertEquals("我的收藏",p.textContent("#title"));
        assertEquals("月夜车站",p.textContent("#works article h3"));
        return JsonParser.parseString(r.text()).getAsJsonObject();
    }
    private void note(Page p,String text) {
        assertEquals("",p.inputValue("[name=note]"));
        p.fill("[name=note]",text);
        p.click(".note [type=submit]");
        p.waitForSelector(".note button:text-is('已保存')");
        p.click("#refresh");
        ready(p,1);
        assertEquals(text,p.inputValue("[name=note]"));
    }
    private void picture(Page p,String name) {
        p.waitForFunction("[...document.querySelectorAll('.frame img')].every(i=>i.naturalWidth>0 && getComputedStyle(i).objectFit==='contain')");
        assertEquals(true,p.evaluate("document.documentElement.scrollWidth<=innerWidth"));
        p.screenshot(new Page.ScreenshotOptions().setFullPage(true).setPath(Path.of("target",name+".png")));
    }
    private String cookie(Page p) {
        return p.context().cookies(ORIGIN).stream().filter(c->c.name.equals("WORLD_JAVA_SESSION"))
            .map(c->c.name+"="+c.value).findFirst().orElseThrow();
    }
    // Check the actual view sent to WebGL without exporting pixels or adding a debug API.
    private void moveAndReset(Page p) {
        p.evaluate("""
            () => {
                const gl = document.querySelector('canvas.free-view').getContext('webgl2');
                const program = gl.getParameter(gl.CURRENT_PROGRAM);
                const eye = gl.getUniformLocation(program, 'eye');
                const start = gl.getUniform(program, eye);
                window.travelled = () => Math.hypot(...gl.getUniform(program, eye).map((v,i) => v-start[i]));
            }
            """);
        p.keyboard().down("w");
        try { p.waitForFunction("travelled() > 0.15"); }
        finally { p.keyboard().up("w"); }
        p.keyboard().press("r");
        p.waitForFunction("travelled() === 0");
    }
    private void walk(Page p,String id, boolean all) {
        String link=ORIGIN+"/walk.html?exhibition="+id;
        assertEquals(link,p.evalOnSelector("#enter-walk","a=>a.href"));
        p.click("#enter-walk");
        p.waitForSelector("#room[data-style=atrium] canvas.free-view[data-loaded='2']");
        if (all) {
            p.screenshot(new Page.ScreenshotOptions().setPath(Path.of("target","atrium.png")));
            moveAndReset(p);
            p.click("button[data-style=heritage]");
            p.waitForSelector("#room[data-style=heritage] canvas.free-view[data-loaded='2']");
            moveAndReset(p);
            for (String style:List.of("rouge","salon","light")) {
                p.click("button[data-style="+style+"]");
                p.waitForSelector("#room[data-style="+style+"] [data-art='0'] img");
                p.waitForFunction("[...document.querySelectorAll('[data-art] img')].every(i=>i.naturalWidth>0)");
                assertEquals(2,p.locator("[data-art] img").count());
                p.locator("[data-art='0']").evaluate("el=>el.click()");
                p.waitForSelector("#closeup:visible");
                p.waitForFunction("document.querySelector('[data-art=\\\"0\\\"] img').src.endsWith('/original')");
                p.keyboard().press("Escape");
            }
        }
        p.click(".walk-identity a");
        p.waitForSelector("#wall .exhibit");
        assertEquals(2,p.locator("#wall .exhibit").count());
    }
    private void exhibit(Browser browser, Page a, Page b, Page admin, long moon,long forest) {
        assertTrue(b.request().delete(ORIGIN+"/api/collection/"+forest,write()).ok());
        a.click("[data-room=exhibitions]");
        a.click("#new-exhibition");
        a.fill("#exhibition-form [name=title]","等到月亮上山");
        a.fill("#exhibition-form [name=intro]","沿着暮色穿过松林，在最后一班车到来之前，看一眼天边。");
        for(long id:List.of(forest,moon)) a.click("#picker [data-id='"+id+"']");
        var first=a.locator("#lineup [data-id='"+moon+"']");
        var second=a.locator("#lineup [data-id='"+forest+"']");
        first.locator(".move-up").click();
        first.locator("[name=frame]").selectOption("black");
        first.locator("[name=caption]").fill("月台上，第一位旅客在等谁？");
        second.locator("[name=frame]").selectOption("ivory");
        a.click("#save-exhibition");
        a.waitForSelector("#publish-exhibition:visible");
        String id=a.getAttribute("#exhibition-view","data-id");
        String url=ORIGIN+"/api/exhibitions/"+id;
        assertEquals(404,b.request().get(url).status());
        assertTrue(list(b,"exhibitions").isEmpty());
        var guest=open(browser,390);
        guest.navigate(ORIGIN+"/walk.html?exhibition="+id);
        guest.waitForSelector(".walk-empty h1:has-text('暂未开放')");
        assertEquals(0,guest.locator("canvas").count());
        assertEquals("black",a.locator("#wall article").first().getAttribute("data-frame"));
        walk(a,id,true);
        a.click("#edit-exhibition");
        assertEquals("月台上，第一位旅客在等谁？",first.locator("[name=caption]").inputValue());
        second.locator("[name=caption]").fill("另一边的太阳，还没落下。");
        a.click("#save-exhibition");
        a.click("#publish-exhibition");
        a.waitForSelector("#withdraw-exhibition:visible");
        assertFalse(b.request().get(url).text().contains("私人A"));
        a.click("[data-room=museums]");
        a.click("#my-museum");
        a.click("#edit-museum");
        a.fill("#museum-form [name=name]","下一站美术馆");
        a.check("#museum-form [name=published]");
        a.click("#save-museum");
        a.waitForSelector("#museum-title:text-is('下一站美术馆')");
        guest.navigate(ORIGIN+"/?museum=curator");
        guest.click(".museum-shows a:has-text('入馆漫游')");
        guest.waitForSelector("canvas[data-loaded='2']");
        assertEquals(401,guest.request().get(ORIGIN+"/api/me").status());
        b.click("[data-room=museums]");
        b.click(".visit-exhibition");
        b.click(".museum-shows a:has-text('查看展墙')");
        b.waitForSelector("#wall .exhibit");
        assertFalse(b.isVisible("#withdraw-exhibition"));
        assertEquals("月台上，第一位旅客在等谁？",b.locator("#wall .plaque").first().textContent());
        picture(b,"exhibition-mobile");
        walk(b,id,false);
        b.setViewportSize(1440,1024);
        picture(b,"exhibition");
        b.click("#work-"+forest+" .collect");
        b.waitForSelector("#work-"+forest+" .collect:text-is('已收藏')");
        String resource=ORIGIN+"/api/admin/holdings/"+moon;
        assertTrue(admin.request().post(resource+"/suspend",write()).ok());
        b.click("#refresh-exhibition");
        b.waitForFunction("!busy && document.querySelectorAll('#wall article').length===1");
        assertEquals(forest,list(b,"exhibitions").get(0).getAsJsonObject().get("coverId").getAsLong());
        assertEquals(forest,list(b,"museums").get(0).getAsJsonObject().get("coverId").getAsLong());
        guest.reload();
        guest.waitForSelector("canvas[data-loaded='1']");
        assertTrue(admin.request().post(resource+"/restore",write()).ok());
        b.click("#refresh-exhibition");
        b.waitForFunction("!busy && document.querySelectorAll('#wall article').length===2");
        a.navigate(ORIGIN+"/?exhibition="+id);
        a.click("#withdraw-exhibition");
        a.waitForSelector("#publish-exhibition:visible");
        assertEquals(404,b.request().get(url).status());
        guest.reload();
        guest.waitForSelector(".walk-empty h1:has-text('暂未开放')");
        b.click("#refresh-exhibition");
        b.waitForSelector("#message:has-text('找不到这场展览')");
        assertEquals(0,b.locator("#wall").count());
        assertEquals(0,list(b,"museums").get(0).getAsJsonObject().get("count").getAsInt());
        assertEquals(2,list(b,"collection").size());
        assertTrue(list(b,"collection").toString().contains("私人B"));
    }
    @Test void publicGallery() throws Exception {
        try (var pw=Playwright.create();var browser=edge(pw)) {
            Page admin=login(browser,"operator","gallery-ops");
            Page a=login(browser,"curator","gallery-a"), b=login(browser,"visitor","gallery-b");
            assertTrue(list(admin,"admin/holdings").isEmpty() && list(a,"collection").isEmpty() && list(b,"collection").isEmpty());
            byte[] art=Drawings.moon();
            var first=upload(a,"月夜车站",art,false);
            long moon=first.get("artifactId").getAsLong();
            assertFalse(first.get("matched").getAsBoolean());
            note(a,"私人A");
            var second=upload(b,"不同解读",art,false);
            assertTrue(second.get("matched").getAsBoolean());
            assertEquals(moon,second.get("artifactId").getAsLong());
            assertNotEquals(a.evaluate("uploads[0]"),b.evaluate("uploads[0]"));
            note(b,"私人B");
            assertFalse(list(a,"collection").toString().contains("私人B"));
            assertFalse(list(b,"collection").toString().contains("私人A"));
            picture(a,"world-desktop");
            a.click(".remove"); ready(a,0);
            a.click("[data-room=public]"); ready(a,1);
            assertFalse(list(a,"holdings").get(0).getAsJsonObject().has("note"));
            var urls=List.of("original","thumbnail","download").stream().map(v->ORIGIN+"/media/"+moon+"/"+v).toList();
            for (String url:urls) {
                var r=b.request().get(url);
                assertTrue(r.ok());
                if (!url.endsWith("thumbnail")) assertArrayEquals(art,r.body());
            }
            admin.click("#refresh");ready(admin,1);
            admin.click("#queue summary");
            assertTrue(admin.textContent("#tasks").contains("生成缩略图") && admin.textContent("#tasks").contains("清理副本"));
            admin.click("#works button:text-is('下架')");
            admin.waitForSelector("#works button:text-is('恢复')");
            for (Page p:List.of(a,b)) {
                p.click("#refresh");ready(p,0);
                for(String url:urls) assertEquals(404,p.request().get(url).status());
            }
            upload(a,"月夜车站",art,true);
            admin.click("#works button:text-is('恢复')");
            admin.waitForSelector("#works button:text-is('下架')");
            b.setViewportSize(375,812);
            b.click("#refresh");ready(b,1);
            assertEquals("私人B",b.inputValue("[name=note]"));
            picture(b,"world-narrow");
            for(String url:urls) assertTrue(b.request().get(url).ok());
            a.click("#refresh"); ready(a,1);
            a.click(".collect");
            note(a,"私人A");
            long forest=ConcurrentUploads.submit(cookie(a),cookie(b),Drawings.forest());
            for(Page p:List.of(a,b)) assertEquals(2,list(p,"collection").size());
            System.out.println("PASS HTTP: 20 concurrent requests, 1 created, 19 matched, 2 collectors");
            exhibit(browser,a,b,admin,moon,forest);
            b.click("#session");ready(b,2);
            assertEquals(401,b.request().get(ORIGIN+"/api/me").status());
            assertTrue(errors.isEmpty(),errors.toString());
            System.out.println("PASS Edge "+browser.version()+": collections, suspensions, 5 room styles, museums, withdrawals, narrow screens");
        }
    }
}
