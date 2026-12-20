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
    private void lobby(Page p) {
        p.waitForFunction("!busy && room==='lobby' && document.querySelectorAll('[data-shelf=public] img').length===2");
        assertTrue(p.locator("#works article").count()==0);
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
        if (!name.equals("operator")) {
            assertTrue(p.isVisible(".inaugural"));
            assertTrue(p.isDisabled("#surprise"));
            p.click("[data-room=public]");ready(p,0);
        }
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
        p.click("[data-desk-view=arrange]");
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
    private void exhibit(Browser browser, Page a, Page b, Page admin, long moon,long forest) throws Exception {
        assertTrue(b.request().delete(ORIGIN+"/api/collection/"+forest,write()).ok());
        a.click("[data-room=exhibitions]");
        a.click("#new-exhibition");
        a.fill("#exhibition-form [name=title]","等到月亮上山");
        a.fill("#exhibition-form [name=intro]","沿着暮色穿过松林，在最后一班车到来之前，看一眼天边。");
        for(long id:List.of(forest,moon)) a.click("#picker [data-id='"+id+"']");
        var first=a.locator("#lineup [data-id='"+moon+"']");
        var second=a.locator("#lineup [data-id='"+forest+"']");
        first.locator(".drag-handle").dragTo(second);
        assertEquals(Long.toString(moon),a.getAttribute("#lineup article","data-id"));
        first.locator(".move-down").click();
        first.locator(".move-up").click();
        first.locator("[name=frame]").selectOption("black");
        first.locator("[name=caption]").fill("月台上，第一位旅客在等谁？");
        second.locator("[name=frame]").selectOption("ivory");
        assertEquals("true",a.getAttribute("#studio-status","data-dirty"));
        assertEquals("black",first.getAttribute("data-frame"));
        assertEquals("月台上，第一位旅客在等谁？",first.locator(".plaque").textContent());
        a.evaluate("window.confirmBeforeLeave=window.confirm;window.confirm=()=>false");
        a.click("[data-room=lobby]");
        assertEquals(2,a.locator("#lineup article").count());
        a.evaluate("window.confirm=window.confirmBeforeLeave;void 0");
        a.click("#save-exhibition");
        a.waitForSelector("#publish-exhibition:visible");
        String id=a.getAttribute("#exhibition-view","data-id");
        String url=ORIGIN+"/api/exhibitions/"+id;
        assertEquals(404,b.request().get(url).status());
        assertTrue(list(b,"exhibitions").isEmpty());
        a.click("#visitor-preview");
        a.waitForSelector("#exhibition-view[data-visitor=true]");
        assertFalse(a.isVisible("#publish-exhibition"));
        assertFalse(a.isVisible("#save-poster"));
        assertEquals(404,b.request().get(url).status());
        a.click("#visitor-preview");
        a.waitForSelector("#publish-exhibition:visible");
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
        var poster = a.waitForDownload(() -> a.click("#save-poster"));
        assertEquals("Meme-World-Exhibition-"+id+".png",poster.suggestedFilename());
        poster.saveAs(Path.of("target","desktop-poster.png"));
        var souvenir = javax.imageio.ImageIO.read(poster.path().toFile());
        assertEquals(1440,souvenir.getWidth());
        assertTrue(souvenir.getHeight()>=1920);
        a.click("[data-room=museums]");
        a.click("#my-museum");
        a.click("#edit-museum");
        a.fill("#museum-form [name=name]","下一站美术馆");
        a.fill("#museum-form [name=motto]","末班车抵达之前，先看一眼月亮。");
        a.check("#museum-form [name=emblem][value=sprout]");
        a.check("#museum-form [name=coverId][value='"+forest+"']");
        a.check("#museum-form [name=featuredId][value='"+id+"']");
        a.check("#museum-form [name=published]");
        a.click("#save-museum");
        a.waitForSelector("#museum-title:text-is('下一站美术馆')");
        a.waitForSelector("#recent-collection img");
        assertTrue(a.getAttribute("#museum-cover img","src").contains("/"+forest+"/"));
        assertEquals("sprout",a.getAttribute("#museum-emblem","data-emblem"));
        assertTrue(a.isVisible(".museum-shows .featured-show"));
        a.click("#preview-museum");a.waitForSelector("#exit-museum-preview");
        assertEquals(0,a.locator("#private-links,#recent-collection,#museum-form").count());
        picture(a,"desktop-museum");
        a.click("#exit-museum-preview");a.waitForSelector("#edit-museum");
        a.click("#brand-home");lobby(a);
        assertTrue(a.textContent("[data-shelf=exhibitions]").contains("等到月亮上山"));
        picture(a,"desktop-lobby");
        assertTrue(a.locator(".lobby-grid a[href='/?museum=curator']").allTextContents().toString().contains("下一站美术馆"),
            () -> a.textContent("#workspace")+" data: "+a.request().get(ORIGIN+"/api/lobby").text()+" errors: "+errors);
        a.click("[data-shelf=public] .lobby-grid button");
        a.waitForSelector("#history-shows a");
        assertTrue(a.getAttribute("#history-shows a","href").contains("?exhibition="+id+"#work-"));
        assertFalse(a.isVisible("#reflection"));
        a.click("#provenance .close");
        a.click("#surprise");
        a.waitForFunction("!busy && !!document.querySelector('#museum-title,#exhibition-view')");
        System.out.println("PASS desktop: drag order, unsaved guard, visitor checks, PNG poster, custom museum, public lobby, history and random visit");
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
        b.click("#to-finale");
        b.waitForSelector("#wall-collected:has-text('本场已收藏 2 件')");
        b.waitForFunction("document.querySelector('#wall-progress').value===100");
        guestCollect(browser,b,id,forest);
        String resource=ORIGIN+"/api/admin/holdings/"+moon;
        report(b,"#work-"+moon,"演练：请复核这幅画");
        admin.click("#report-inbox");admin.waitForSelector(".report-card.pending");
        assertTrue(admin.getAttribute(".case-actions a","href").endsWith("/"+moon+"/original"));
        admin.setViewportSize(375,812);
        picture(admin,"report-review-mobile");
        decide(admin,".resolve","核对完成，暂停展示");
        admin.click("#moderation-log summary");
        assertEquals(4,admin.locator("#moderation-log p").count());
        assertTrue(admin.textContent("#moderation-log").contains("测试恢复"));
        assertEquals("SUSPENDED",list(b,"reports").get(0).getAsJsonObject().get("outcome").getAsString());
        assertEquals(1,list(a,"reports").size());
        System.out.println("PASS reports: public gallery and wall, private receipt, dismissal, suspension and staff history");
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
    private void guestCollect(Browser browser,Page b,String id,long forest) {
        String wall=ORIGIN+"/?exhibition="+id;
        String path=ORIGIN+"/api/collection/"+forest;
        assertTrue(b.request().delete(path,write()).ok());
        var guest=open(browser,375);
        guest.navigate(wall);
        String button="#work-"+forest+" .collect";
        guest.click(button);
        guest.keyboard().press("Escape");
        guest.waitForSelector("#login:not([open])",new Page.WaitForSelectorOptions().setState(WaitForSelectorState.ATTACHED));
        guest.click(button);
        guest.fill("#login [name=username]","visitor");
        guest.fill("#login [name=password]","gallery-b");
        guest.click("#login .primary");
        guest.waitForSelector(button+":text-is('已收藏')");
        assertEquals(wall,guest.url());
        assertEquals(true,guest.evalOnSelector(button,"el => el.getBoundingClientRect().bottom <= innerHeight+1"));
        assertTrue(list(b,"collection/ids").toString().contains(Long.toString(forest)));
        guest.close();
        assertTrue(b.request().delete(path,write()).ok());
        var walk=open(browser,1440);
        walk.navigate(ORIGIN+"/walk.html?exhibition="+id);
        walk.waitForSelector("canvas[data-loaded='2']");
        // Use the rendered museum's normal pointer hit test, without exporting a scene or camera API.
        var spot=(List<?>)walk.evalOnSelector("canvas.free-view","""
            canvas => {
              for(let y=280;y<630;y+=24) for(let x=45;x<1400;x+=24) {
                canvas.dispatchEvent(new PointerEvent('pointermove',{pointerType:'mouse',clientX:x,clientY:y}));
                if (canvas.classList.contains('aim')) return [x,y];
              }
              return [];
            }""");
        assertEquals(2,spot.size());
        walk.mouse().click((int)spot.get(0),(int)spot.get(1));
        walk.waitForSelector("#walk-collect:visible");
        if (!String.valueOf(forest).equals(walk.getAttribute("#walk-collect","data-artifact-id"))) walk.click("#after");
        assertEquals(String.valueOf(forest),walk.getAttribute("#walk-collect","data-artifact-id"));
        walk.evaluate("window.sameCanvas=document.querySelector('canvas')");
        walk.setViewportSize(375,812);
        walk.click("#walk-collect");
        walk.fill("#walk-login [name=username]","visitor");
        walk.fill("#walk-login [name=password]","gallery-b");
        walk.keyboard().press("ArrowLeft");
        walk.click("#walk-login [type=submit]");
        walk.waitForSelector("#walk-collect:text-is('已收藏')");
        assertEquals(true,walk.evaluate("sameCanvas===document.querySelector('canvas') && document.querySelector('#closeup').scrollWidth<=innerWidth"));
        assertEquals(String.valueOf(forest),walk.getAttribute("#walk-collect","data-artifact-id"));
        walk.keyboard().press("Escape");
        walk.click("button[data-style=rouge]");
        walk.locator("[data-art='1']").evaluate("el=>el.click()");
        walk.waitForSelector("#walk-collect:text-is('已收藏')");
        walk.close();
        assertEquals(2,list(b,"collection/ids").size());
        System.out.println("PASS guest login and save in place: exhibit wall, 3D closeup and along-wall view");
    }

    private void organize(Page p,String button,String text) {
        p.click(button);
        p.fill("#organize-name",text);
        p.click("#organizer .primary");
        p.waitForFunction("!busy && !document.querySelector('#organizer').open");
    }

    private void collectionDesk(Page a,Page p,long moon,long forest) {
        p.click("[data-room=mine]"); ready(p,2);
        assertEquals(Long.toString(forest),p.getAttribute("#works article","data-id"));
        p.selectOption("#collection-order","earliest");
        assertEquals(Long.toString(moon),p.getAttribute("#works article","data-id"));
        p.fill("#collection-search","私人B"); ready(p,1);
        p.check(".pick input");
        p.fill("#collection-search","私人A"); ready(p,0);
        p.fill("#collection-search","");ready(p,2);
        p.check("#works article[data-id='"+forest+"'] .pick input");
        organize(p,"#batch-tag","末班车");
        organize(p,"#batch-folder","晚归");
        p.click("#folder-list button:has-text('晚归')");
        organize(p,"#folder-rename","夜行手记");
        p.click("#refresh");ready(p,2);
        p.click("#folder-list button:has-text('夜行手记')");
        p.fill("#collection-search","末班车");ready(p,2);
        p.click("#tag-list button");
        p.check("#works article[data-id='"+moon+"'] .pick input");
        p.check("#works article[data-id='"+forest+"'] .pick input");
        assertFalse(a.request().get(ORIGIN+"/api/collection/organization").text().contains("末班车"));
        picture(p,"desk");
        p.setViewportSize(375,812);
        picture(p,"desk-narrow");
        p.click("#to-studio");
        p.waitForSelector("#lineup article");
        assertEquals(2,p.locator("#lineup article").count());
        assertEquals(Long.toString(moon),p.getAttribute("#lineup article","data-id"));
        assertEquals("",p.inputValue("#lineup [name=caption]"));
        p.fill("#exhibition-form [name=title]","回程的两张票");
        p.click("#save-exhibition");p.waitForSelector("#publish-exhibition:visible");
        String id=p.getAttribute("#exhibition-view","data-id");
        assertEquals(404,a.request().get(ORIGIN+"/api/exhibitions/"+id).status());
        assertFalse(p.innerText("#wall").contains("末班车"));
        p.click("[data-room=mine]");ready(p,2);
        p.click("#folder-list button:has-text('夜行手记')");
        p.click("#select-page");p.click("#batch-folder");p.click("#organizer .danger");ready(p,0);
        p.click("#reset-filters");ready(p,2);
        p.click("#clear-picks");
        System.out.println("PASS desk: private search, tags, folder create/rename/remove, ordered selection to private exhibition");
    }

    // A fake study manifest and one synthetic drawing exercise the shared UI without a real study ticket or snapshot.
    private void studyHasNoCollectionControls(Browser browser,byte[] drawing) {
        var p=open(browser,375);
        var requests=new ArrayList<String>();
        p.onRequest(r -> { if (r.url().startsWith(ORIGIN+"/api/")) requests.add(r.url()); });
        p.route("**/study/pieces",route -> route.fulfill(new Route.FulfillOptions().setContentType("application/json")
            .setBody("[{\"id\":1,\"width\":960,\"height\":660}]")));
        p.route("**/study/1/*",route -> route.fulfill(new Route.FulfillOptions().setContentType("image/png").setBodyBytes(drawing)));
        p.navigate(ORIGIN+"/walk.html?study#style=rouge");
        p.locator("[data-art='0']").evaluate("el=>el.click()");
        p.waitForSelector("#closeup:visible");
        assertEquals(0,p.locator("#walk-login,#walk-collect").count());
        assertTrue(requests.isEmpty());
        p.close();
        System.out.println("PASS synthetic study closeup: no login, collection action or account requests");
    }

    private void register(Page p,String form,String name,String code,String password) {
        p.click(form+" [data-join]");
        if (form.equals("#login")) picture(p,"invitation");
        p.fill(form+" [name=username]",name);
        p.fill(form+" [name=password]",password);
        p.fill(form+" [name=invitation]",code);
        p.fill(form+" [name=confirmation]","not-the-same");
        p.click(form+" [type=submit]");
        p.waitForSelector(form+" [role=alert]:has-text('不一致')");
        p.fill(form+" [name=confirmation]",password);
        var result=p.waitForResponse(ORIGIN+"/api/register",()->p.click(form+" [type=submit]"));
        assertEquals(200,result.status());
        assertFalse(p.url().contains(code));
    }

    private String residentDraft(Page p,String mark) {
        p.click("[data-room=mine]");ready(p,1);
        note(p,mark+"手记");
        p.click("#select-page");
        organize(p,"#batch-tag",mark+"标签");
        organize(p,"#batch-folder",mark+"画册");
        p.click("#to-studio");
        p.fill("#exhibition-form [name=title]",mark+"草稿");
        p.click("#save-exhibition");p.waitForSelector("#publish-exhibition:visible");
        return p.getAttribute("#exhibition-view","data-id");
    }

    private void openHome(Page p,Page other,String name,String museum) {
        p.click("#identity");p.waitForSelector("#edit-museum:visible");p.waitForFunction("!busy");
        assertTrue(p.isHidden("#share-museum"));
        assertTrue(p.isVisible("#next-visit:text-is('回到预览')"));
        assertEquals(404,other.request().get(ORIGIN+"/api/museums/"+name).status());
        p.click("#edit-museum");
        p.fill("#museum-form [name=name]",museum);
        p.selectOption("#museum-form [name=theme]","pine");
        assertEquals("pine",p.getAttribute(".exhibition-heading","data-theme"));
        p.check("#museum-form [name=published]");
        p.click("#save-museum");p.waitForSelector("#museum-title:text-is('"+museum+"')");
        p.waitForFunction("!busy");
        p.click("#share-museum");
        p.waitForSelector(".share-note:has-text('本机地址')");
        assertEquals(true,p.evaluate("document.documentElement.scrollWidth<=innerWidth"));
    }

    private void returnAndVisit(Page p,String me,String password,String ownMark,String otherMark,String host,String otherHome) {
        p.click("#session");lobby(p);
        assertEquals(401,p.request().get(ORIGIN+"/api/me").status());
        p.click("#session");
        assertTrue(p.isHidden("#login [name=invitation]"));
        assertTrue(p.inputValue("#login [name=invitation]").isEmpty());
        p.fill("#login [name=username]",me);
        p.fill("#login [name=password]",password);
        p.click("#login .primary");p.waitForSelector("#identity:text-is('"+me+"')");lobby(p);
        p.click("#identity");p.click("#private-links [data-go=mine]");ready(p,1);
        assertEquals(ownMark+"手记",p.inputValue("[name=note]"));
        assertTrue(p.textContent("#folder-list").contains(ownMark+"画册"));
        assertTrue(p.textContent("#tag-list").contains(ownMark+"标签"));
        assertFalse(p.request().get(ORIGIN+"/api/collection/organization").text().contains(otherMark));
        String shows=list(p,"exhibitions").toString();
        assertTrue(shows.contains(ownMark+"草稿"));
        assertFalse(shows.contains(otherMark+"草稿"));
        p.click("[data-room=museums]");
        p.click("#works [data-id='"+host+"'] .visit-exhibition");
        p.waitForSelector("#museum-title:text-is('"+otherHome+"')");
        assertFalse(p.isVisible("#edit-museum"));
        assertFalse(p.isVisible("#private-links"));
        assertEquals("pine",p.getAttribute(".exhibition-heading","data-theme"));
        assertTrue(p.isVisible("#share-museum"));
        assertFalse(p.innerText("#exhibition-page").contains(otherMark));
    }

    private void invitedResidents(Browser browser,long moon) {
        var codes=System.getenv("WORLD_LAB_INVITES").split(",");
        String passA=UUID.randomUUID().toString(), passB=UUID.randomUUID().toString();
        var a=open(browser,375);var b=open(browser,375);
        a.navigate(ORIGIN);a.click("#session");
        register(a,"#login","Lake_01",codes[0],passA);
        a.waitForSelector("#museum-label:has-text('仅自己可见')");
        assertEquals("lake_01",a.textContent("#identity"));
        a.waitForSelector("#next-visit:text-is('去挑选作品')");
        a.waitForFunction("!busy");
        picture(a,"new-home");
        a.click("#next-visit");ready(a,2);
        a.click("#works [data-id='"+moon+"'] .collect");ready(a,1);
        String preview=residentDraft(a,"湖畔");
        assertFalse(a.isVisible("#share-exhibition"));
        a.click("#publish-exhibition");a.waitForSelector("#withdraw-exhibition:visible");
        a.click("#share-exhibition");a.waitForSelector(".share-note:has-text('本机地址')");
        b.navigate(ORIGIN+"/walk.html?exhibition="+preview+"#style=rouge");
        b.locator("[data-art='0']").evaluate("el=>el.click()");
        b.click("#walk-collect");
        register(b,"#walk-login","pine-02",codes[1],passB);
        b.waitForSelector("#walk-collect:text-is('已收藏')");
        assertEquals(Long.toString(moon),b.getAttribute("#walk-collect","data-artifact-id"));
        b.navigate(ORIGIN);lobby(b);
        a.click("#withdraw-exhibition");a.waitForSelector("#publish-exhibition:visible");
        String second=residentDraft(b,"松风");
        assertEquals(404,a.request().get(ORIGIN+"/api/exhibitions/"+second).status());
        assertEquals(404,b.request().get(ORIGIN+"/api/exhibitions/"+preview).status());
        openHome(a,b,"lake_01","雨后图书馆");
        openHome(b,a,"pine-02","山间小屋");
        returnAndVisit(a,"lake_01",passA,"湖畔","松风","pine-02","山间小屋");
        returnAndVisit(b,"pine-02",passB,"松风","湖畔","lake_01","雨后图书馆");
        a.close();b.close();
        System.out.println("PASS invited residents: signup at home and in walk, shared work, private edits, logout and return, mutual visits");
    }

    private void loginToShelf(Page p,String name,String password,int count) {
        p.click("#session");
        p.fill("#login [name=username]",name);
        p.fill("#login [name=password]",password);
        p.click("#login .primary");
        p.waitForSelector("#identity:text-is('"+name+"')");lobby(p);
        p.click("[data-room=local]");ready(p,count);
        p.waitForSelector("#local-owner:has-text('"+name+"')");
    }

    private void saveLocal(Page p,byte[] data,String title,int count) {
        p.click("#local-add");
        p.setInputFiles("#local-picker input",new FilePayload("private-name.png","image/png",data));
        p.waitForSelector("#local-preview:visible");
        p.fill("#local-editor [name=title]",title);
        p.press("#local-editor [name=title]","Enter");
        ready(p,count);
    }

    private FilePayload exportAlbum(Page p) throws Exception {
        p.click("#album-backup summary");
        assertTrue(p.isVisible("#album-backup strong:has-text('未加密')"));
        assertEquals(true,p.evaluate("document.documentElement.scrollWidth<=innerWidth"));
        var download=p.waitForDownload(()->p.click("#album-export"));
        assertTrue(download.suggestedFilename().endsWith(".mwalbum"));
        return new FilePayload(download.suggestedFilename(),"application/octet-stream",java.nio.file.Files.readAllBytes(download.path()));
    }

    private void importAlbum(Page p,FilePayload file,String expected,int count) {
        if (!p.isVisible("#album-import")) p.click("#album-backup summary");
        p.waitForFileChooser(()->p.click("#album-import")).setFiles(file);
        p.waitForSelector("#message:has-text('"+expected+"')");
        ready(p,count);
    }

    // A valid checksum is not authorization or proof that the manifest and images are sound.
    private FilePayload changedAlbum(FilePayload file,java.util.function.Consumer<JsonArray> change) throws Exception {
        int end=32;
        while (file.buffer[end]!='\n') end++;
        var utf8=java.nio.charset.StandardCharsets.UTF_8;
        var manifest=JsonParser.parseString(new String(file.buffer,32,end-32,utf8)).getAsJsonObject();
        change.accept(manifest.getAsJsonArray("entries"));
        var body=new java.io.ByteArrayOutputStream();
        body.writeBytes(manifest.toString().getBytes(utf8));
        body.write(file.buffer,end,file.buffer.length-end);
        var result=new java.io.ByteArrayOutputStream();
        result.writeBytes(java.security.MessageDigest.getInstance("SHA-256").digest(body.toByteArray()));
        body.writeTo(result);
        return new FilePayload("changed.mwalbum",file.mimeType,result.toByteArray());
    }

    private void restoreAlbum(Browser browser,FilePayload backup,byte[] original) throws Exception {
        try (var fresh=browser.newContext(new Browser.NewContextOptions().setLocale("zh-CN").setViewportSize(375,812))) {
            fresh.setDefaultTimeout(18000);
            var p=fresh.newPage();
            p.onPageError(errors::add);
            p.navigate(ORIGIN);lobby(p);
            loginToShelf(p,"visitor","gallery-b",0);
            var requests=new ArrayList<String>();
            fresh.onRequest(r->{if(r.url().startsWith("http")) requests.add(r.url());});
            fresh.setOffline(true);
            var prompts=new ArrayList<String>();
            p.onDialog(d->{
                prompts.add(d.message());
                if (prompts.size()==1) d.dismiss(); else d.accept();
            });
            var broken=backup.buffer.clone();
            broken[broken.length-1]^=1;
            importAlbum(p,new FilePayload("broken.mwalbum",backup.mimeType,broken),"校验失败",0);
            importAlbum(p,changedAlbum(backup,entries->{while (entries.size()<201) entries.add(entries.get(0));}),"超过 200 件",0);
            importAlbum(p,changedAlbum(backup,entries->entries.get(2).getAsJsonObject().add("id",entries.get(0).getAsJsonObject().get("id"))),"记录无效",0);
            importAlbum(p,changedAlbum(backup,entries->entries.get(2).getAsJsonObject().addProperty("type","image/jpeg")),"无法读取图片",0);
            assertTrue(prompts.isEmpty());
            importAlbum(p,backup,"已取消恢复",0);
            assertTrue(prompts.getFirst().contains("3 件") && prompts.getFirst().contains("visitor"));
            p.click("#refresh");ready(p,0);
            importAlbum(p,backup,"新增 3 件，跳过已有 0 件",3);
            // Same order and bytes, including UUIDs, millisecond timestamps, private fields and all originals.
            assertArrayEquals(backup.buffer,exportAlbum(p).buffer);
            p.fill("#local-search","下一趟");ready(p,1);
            assertEquals("留在本机的落日",p.textContent("#works h3"));
            assertEquals(List.of("远行","海边"),p.locator(".personal span").allTextContents());
            var download=p.waitForDownload(()->p.click(".local-export"));
            assertArrayEquals(original,java.nio.file.Files.readAllBytes(download.path()));
            p.click(".local-edit");p.fill("#local-editor [name=title]","恢复后改名");
            p.click("#local-editor .primary");ready(p,1);
            p.fill("#local-search","松林");p.click(".local-delete");ready(p,0);
            saveLocal(p,original,"同图不同记录",3);
            importAlbum(p,backup,"新增 1 件，跳过已有 2 件",4);
            importAlbum(p,backup,"新增 0 件，跳过已有 3 件",4);
            p.click("#refresh");ready(p,4);
            assertEquals(Set.of("同图不同记录","恢复后改名","松林来信","月光下的站台"),new HashSet<>(p.locator("#works h3").allTextContents()));
            assertTrue(requests.isEmpty(),requests.toString());
        }
        System.out.println("PASS local backup: new offline context, integrity, cancel, exact round trip, same-image IDs and edit-safe repeat restore");
    }

    private void localAlbum(Page p,Page admin) throws Exception {
        assertFalse(p.isVisible("[data-room=local]"));
        assertFalse(admin.isVisible("[data-room=local]"));
        loginToShelf(p,"visitor","gallery-b",0);
        var original=Drawings.sunset(729);
        FilePayload backup;
        var http=new ArrayList<String>();
        java.util.function.Consumer<Request> listen=r->{if(r.url().startsWith("http")) http.add(r.method()+" "+r.url());};
        p.onRequest(listen);
        p.context().setOffline(true);
        try {
            p.click("#local-add");
            p.setInputFiles("#local-picker input",new FilePayload("invalid.png","image/png",new byte[]{0,1,2}));
            p.waitForSelector("#local-editor [role=alert]:visible");
            assertTrue(p.isDisabled("#local-editor .primary"));
            p.click("#local-editor .close");
            saveLocal(p,Drawings.moon(),"月光下的站台",1);
            saveLocal(p,Drawings.forest(),"松林来信",2);
            saveLocal(p,original,"备用小稿",3);
            var first=p.locator("#works article").first();
            first.locator(".local-edit").click();
            p.fill("#local-editor [name=title]","留在本机的落日");
            p.fill("#local-editor [name=tags]","远行，海边,远行");
            p.fill("#local-editor [name=description]","下一趟车到站之前，记下这片天空。");
            p.click("#local-editor .primary");ready(p,3);
            assertEquals(2,first.locator(".personal span").count());
            p.setViewportSize(1440,900);picture(p,"local-album");
            p.setViewportSize(375,812);picture(p,"local-album-mobile");
            for (String query:List.of("落日","海边","下一趟")) {
                p.fill("#local-search",query);ready(p,1);
                assertEquals("留在本机的落日",p.textContent("#works h3"));
            }
            p.fill("#local-search","不匹配");ready(p,0);
            p.fill("#local-search","远行");ready(p,1);
            p.click("#works .frame");p.waitForSelector("#local-view img:visible");
            p.keyboard().press("Escape");
            var export=p.waitForDownload(()->p.click(".local-export"));
            assertArrayEquals(original,java.nio.file.Files.readAllBytes(export.path()));
            backup=exportAlbum(p); // Only one card matches the current filter, but all three belong in the download.
            p.click(".local-share button");
            assertTrue(p.inputValue("#upload [name=title]").isEmpty());
            p.fill("#upload [name=title]","取消贡献");
            p.press("#upload [name=title]","Enter");
            assertTrue(p.isVisible("#upload"));
            p.check("#upload [name=consent]");p.click("#upload .close");
            p.fill("#local-search","松林");p.click(".local-delete");ready(p,0);
            p.click("#refresh");ready(p,2);
            assertTrue(http.isEmpty(),http.toString());
        } finally {
            p.context().setOffline(false);
            p.offRequest(listen);
        }
        assertEquals(2,list(p,"holdings").size());
        p.reload();lobby(p);
        p.click("[data-room=local]");p.waitForSelector("#local-search");ready(p,2);
        assertTrue(p.textContent("#works").contains("下一趟"));
        var other=p.context().newPage();
        other.navigate(ORIGIN);other.click("[data-room=local]");other.waitForSelector(".local-export");
        other.locator(".local-edit").first().click();
        other.fill("#local-editor [name=title]","旧页面的修改");
        p.locator(".local-edit").first().click();
        p.fill("#local-editor [name=title]","第二次修改的落日");
        p.click("#local-editor .primary");p.waitForSelector("#works h3:text-is('第二次修改的落日')");
        other.click("#local-editor .primary");
        other.waitForSelector("#local-editor [role=alert]:has-text('另一页')");
        p.click("#session");lobby(p);
        other.waitForSelector("#session:text-is('登录')");
        assertFalse(other.textContent("body").contains("下一趟"));other.close();
        loginToShelf(p,"curator","gallery-a",0);
        assertFalse(p.textContent("body").contains("下一趟"));
        importAlbum(p,backup,"备份账号与当前账号不同",0);
        restoreAlbum(p.context().browser(),backup,original);
        p.click("#session");lobby(p);
        loginToShelf(p,"visitor","gallery-b",2);
        p.fill("#local-search","海边");ready(p,1);
        p.click(".local-share button");
        assertFalse(p.isChecked("#upload [name=consent]"));
        assertTrue(p.inputValue("#upload [name=title]").isEmpty());
        p.fill("#upload [name=title]","橙色天空");
        p.check("#upload [name=consent]");
        p.evaluate("""
            () => { const original=window.fetch; window.fetch=function(url,init){
              if(url==='/api/contributions') {
                const data=init.body;
                window.shelfFields=[...data.keys()].sort().join(',')+';'+data.get('image').name+';'+data.get('title')+';'+data.get('destination');
              }
              return original.apply(this,arguments);
            }; }
            """);
        var response=p.waitForResponse(ORIGIN+"/api/contributions",()->p.click("#upload .primary"));
        assertTrue(response.ok());
        assertEquals("destination,image,requestId,title;artwork.png;橙色天空;public",p.evaluate("shelfFields"));
        var receipt=JsonParser.parseString(response.text()).getAsJsonObject();
        assertFalse(receipt.get("matched").getAsBoolean());
        String id=receipt.get("artifactId").getAsString();
        assertArrayEquals(original,p.request().get(ORIGIN+"/media/"+id+"/original").body());
        p.waitForSelector("#message:has-text('本机副本')");
        assertTrue(p.textContent("#works").contains("下一趟"));
        assertTrue(list(p,"collection").toString().contains("橙色天空"));
        assertFalse(list(p,"collection").toString().contains("下一趟"));
        p.click(".local-delete");ready(p,0);
        p.click("#refresh");ready(p,1);
        assertTrue(list(p,"holdings").toString().contains("橙色天空"));
        assertTrue(list(p,"collection").toString().contains("橙色天空"));
        System.out.println("PASS local album: offline zero HTTP, byte-exact export, separate identities, tab logout, explicit public copy, independent removal");
    }

    private void desktopCollection(Page p, Page other, byte[] art) {
        p.click("[data-room=mine]");ready(p,2);
        p.click("[data-desk-view=wall]");
        p.locator("#works .frame").first().click();
        p.waitForSelector("#desk-viewer[open] .desk-copy:enabled");
        String first = p.getAttribute("#desk-viewer","data-id");
        p.keyboard().press("ArrowRight");
        assertNotEquals(first,p.getAttribute("#desk-viewer","data-id"));
        p.keyboard().press("ArrowLeft");
        assertEquals(first,p.getAttribute("#desk-viewer","data-id"));
        // Decode the real ClipboardItem in the browser without changing the host clipboard.
        p.evaluate("""
            () => { navigator.clipboard.write = async ([item]) => {
                const png = await item.getType('image/png');
                const bitmap = await createImageBitmap(png);
                window.copied = [bitmap.width, bitmap.height]; bitmap.close();
            }; }
            """);
        p.click("#desk-viewer .desk-copy");
        p.waitForFunction("!busy && window.copied?.[0]===document.querySelector('.desk-original').naturalWidth");
        p.click("#desk-viewer .history-button");
        p.fill("#reflection textarea","一封写给明天的信 <b>只在此地</b>");
        p.click("#reflection button");p.waitForSelector("#reflection button:text-is('已保存')");
        assertFalse(list(other,"collection").toString().contains("写给明天"));
        assertFalse(other.request().get(ORIGIN+"/api/holdings/"+first+"/history").text().contains("写给明天"));
        p.click("#provenance .close");
        p.click("#desk-viewer .close");
        p.evaluate("window.copied=null");
        p.locator("#works article").first().hover();
        p.locator("#works .quick-copy").first().click();
        p.waitForFunction("!busy && window.copied?.[0]===560 && window.copied[1]===680");
        p.fill("#collection-search","写给明天");ready(p,1);
        p.click("[data-desk-view=gallery]");
        p.click("[data-room=lobby]");lobby(p);
        p.click("#start-collecting");ready(p,1);
        assertEquals("写给明天",p.inputValue("#collection-search"));
        assertEquals("gallery",p.getAttribute("#works","data-view"));
        p.click("#reset-filters");ready(p,2);
        p.click("[data-desk-view=wall]");
        Object before = p.evaluate("uploads.length");
        for (String target:List.of("public","local")) {
            p.evaluate("""
                data => {
                  const transfer = new DataTransfer();
                  const file = Uint8Array.from(atob(data),c=>c.charCodeAt(0));
                  transfer.items.add(new File([file],'不自动公开的名字.png',{type:'image/png'}));
                  document.body.dispatchEvent(new DragEvent('drop',{dataTransfer:transfer,bubbles:true,cancelable:true}));
                }
                """,Base64.getEncoder().encodeToString(art));
            p.click("#drop-"+target);
            if (target.equals("public")) {
                p.waitForSelector("#preview:visible");
                assertTrue(p.inputValue("#upload-form [name=title]").isEmpty());
                assertFalse(p.isChecked("#upload-form [name=consent]"));
                p.click("#upload-form .close");
            } else {
                p.waitForSelector("#local-preview:visible");
                p.click("#local-editor .close");ready(p,0);
            }
        }
        assertEquals(before,p.evaluate("uploads.length"));
        System.out.println("PASS desktop collection: view, keyboard navigation, clipboard PNG, reflection, return, drop destinations without upload");
    }

    private void manyWorks(Page p) throws Exception {
        for (int i=1;i<=238;i++) {
            var data=FormData.create().set("title","晚霞习作 "+i).set("destination","public")
                .set("requestId",UUID.randomUUID().toString()).set("image",new FilePayload("sky.png","image/png",Drawings.sunset(i)));
            var response=p.request().post(ORIGIN+"/api/contributions",write().setMultipart(data));
            assertTrue(response.ok(),response.text());
            assertFalse(JsonParser.parseString(response.text()).getAsJsonObject().get("matched").getAsBoolean());
        }
        p.click("[data-room=mine]");ready(p,24);
        assertTrue(p.textContent("#count").contains("240"));
        p.click("[data-desk-view=wall]");
        // The last uploads are first in this view, but last in the 16-per-tick media queue.
        p.waitForFunction("[...document.querySelectorAll('#works .frame img')].slice(0,12).every(i=>i.naturalWidth>0)",
            null,new Page.WaitForFunctionOptions().setTimeout(34000));
        assertEquals(true,p.evaluate("[...document.querySelectorAll('#works .frame img')].every(i=>getComputedStyle(i).objectFit==='contain') && document.documentElement.scrollWidth<=innerWidth"));
        p.screenshot(new Page.ScreenshotOptions().setPath(Path.of("target","desktop-grid.png")));
        p.evaluate("window.scrollTo(0,300);document.querySelector('#brand-home').click()");
        p.waitForFunction("!busy && room==='lobby'");
        p.click("#start-collecting");ready(p,24);
        assertEquals(300,p.evaluate("window.scrollY"));
        p.click("#select-page");
        p.click("#pages button:last-child");
        assertTrue(p.textContent("#pages").contains("2 / 10"));
        p.click("#select-page");
        assertTrue(p.isDisabled("#to-studio"));
        assertTrue(p.textContent("#picked-count").contains("48"));
        organize(p,"#batch-tag","跨页试选");
        p.click("#clear-picks");
        p.click("#refresh");ready(p,24);
        p.fill("#collection-search","跨页试选");
        assertTrue(p.textContent("#count").contains("48"));
        p.check(".pick input");
        String first=p.getAttribute("#works article","data-id");
        p.click("#pages button:last-child");
        p.check(".pick input");
        String second=p.getAttribute("#works article","data-id");
        assertNotEquals(first,second);
        p.fill("#collection-search","月夜车站");ready(p,1);
        p.check(".pick input");
        p.click("#to-studio");p.waitForSelector("#lineup article");
        assertEquals(3,p.locator("#lineup article").count());
        assertEquals(first,p.getAttribute("#lineup article","data-id"));
        assertEquals(second,p.getAttribute("#lineup article:nth-child(2)","data-id"));
        assertEquals("月夜车站",p.textContent("#lineup article:last-child h3"));
        System.out.println("PASS 240 synthetic works: 10 pages, 48-item private tag, 30 limit, cross-page & cross-filter selection order");
    }

    private void report(Page p, String selector, String detail) {
        p.click(selector+" .report-work");
        p.selectOption("#report-dialog select","PRIVACY");
        p.fill("#report-dialog textarea",detail);
        p.click("#report-dialog .primary");
        p.waitForSelector(selector+" .report-work:text-is('查看举报')");
    }
    private void decide(Page p,String button,String reason) {
        p.click(button);
        p.fill("#decision-dialog textarea",reason);
        p.click("#decision-dialog .primary");
        p.waitForFunction("!busy && !document.querySelector('#decision-dialog').open");
    }
    private void dismissReport(Page a,Page b,Page admin) {
        a.setViewportSize(375,812);
        a.click(".report-work");a.click("#report-dialog .close");
        assertTrue(list(a,"reports").isEmpty());
        report(a,"#works","请核对 <b>窗边</b>");
        assertTrue(list(b,"reports").isEmpty());
        a.click("#report-inbox");a.waitForSelector(".report-card.pending");
        assertEquals(0,a.locator(".report-card b").count());
        picture(a,"reports-mobile");
        admin.click("#report-inbox");admin.waitForSelector(".report-card.pending");
        assertTrue(admin.textContent(".report-card").contains("请核对 <b>窗边</b>"));
        assertFalse(admin.textContent(".report-card").contains("私人B"));
        decide(admin,".dismiss","核对原图后未发现问题");
        a.click("#refresh");a.waitForSelector(".reply:has-text('未发现问题')");
        assertEquals("已驳回",a.textContent(".report-card strong"));
        a.click(".dispute");
        a.fill("#feedback-dialog textarea","请再核对 <b>合成图</b>");
        a.click("#feedback-dialog .primary");
        a.waitForSelector(".letter.pending");
        assertTrue(list(b,"feedback").isEmpty());
        admin.click("#feedback-inbox");
        admin.waitForSelector(".letter.pending");
        assertEquals(0,admin.locator(".letter b").count());
        admin.click(".letter .answer");
        admin.fill("#feedback-dialog textarea","已复核，原处理不变");
        admin.click("#feedback-dialog .primary");
        admin.waitForSelector(".letter .reply:has-text('已复核')");
        a.click("#refresh");
        a.waitForSelector(".letter .reply:has-text('已复核')");
        a.click("#write-feedback");
        a.selectOption("#feedback-kind select","BUG");
        a.fill("#feedback-dialog textarea","开馆后第一次加载有点慢");
        a.click("#feedback-dialog .primary");
        a.waitForSelector(".letter.pending:has-text('第一次加载')");
        assertTrue(list(b,"feedback").isEmpty());
        assertEquals(true,a.evaluate("document.documentElement.scrollWidth<=innerWidth"));
        assertEquals(1,list(admin,"admin/actions").size());
        System.out.println("PASS member feedback: private dispute, reply, second letter, original decision retained");
        a.click("[data-room=public]");a.waitForSelector(".report-work");a.setViewportSize(1440,900);
        admin.click("[data-room=admin]");admin.waitForSelector("#works .record");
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
            dismissReport(a,b,admin);
            decide(admin,"#works button:text-is('下架')","测试直接下架");
            admin.waitForSelector("#works button:text-is('恢复')");
            for (Page p:List.of(a,b)) {
                p.click("#refresh");ready(p,0);
                for(String url:urls) assertEquals(404,p.request().get(url).status());
            }
            upload(a,"月夜车站",art,true);
            decide(admin,"#works button:text-is('恢复')","测试恢复");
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
            desktopCollection(a,b,art);
            exhibit(browser,a,b,admin,moon,forest);
            collectionDesk(a,b,moon,forest);
            b.click("#session");lobby(b);
            assertEquals(401,b.request().get(ORIGIN+"/api/me").status());
            studyHasNoCollectionControls(browser,art);
            invitedResidents(browser,moon);
            try (var shared=browser.newContext(new Browser.NewContextOptions().setLocale("zh-CN").setViewportSize(375,812))) {
                shared.onPage(tab -> tab.onPageError(errors::add));
                shared.setDefaultTimeout(18000);
                var shelf=shared.newPage();
                shelf.onDialog(Dialog::accept);
                shelf.navigate(ORIGIN);lobby(shelf);
                localAlbum(shelf,admin);
            }
            manyWorks(a);
            assertTrue(errors.isEmpty(),errors.toString());
            System.out.println("PASS Edge "+browser.version()+": collections, suspensions, 5 room styles, museums, withdrawals, narrow screens");
        }
    }
}
