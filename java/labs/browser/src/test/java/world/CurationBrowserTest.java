package world;

import com.google.gson.*;
import com.microsoft.playwright.*;
import com.microsoft.playwright.options.*;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static world.BrowserAcceptanceTest.*;

/** An independent empty lab. No media inputs, live model only with verify.ps1 -LiveZhaoXi. */
class CurationBrowserTest {
    private static final Gson JSON = new Gson();
    private static final String SHOWS="/api/agent/exhibitions";
    private static final String[] TITLES={"月夜车站","松林落日","雨中的站台","暖灯下的家","白昼球场"};
    private static final String[] DESCRIPTIONS={"猫在月台等末班车，车还没来","松林的红日落下，下班路途的转折",
        "通勤途中雨落在站台上，伞下仍在等待","终于到家，窗里透着温暖灯光","正午球场的决赛，观众沸腾"};
    private static final String[] MOODS={"疲惫","平静","怅然","安心","激动"};
    private static final String[] SCENES={"晚归","暮色","雨夜","归家","运动"};
    private final HttpClient agent=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    private static byte[] drawing(int n) throws Exception {
        if (n==0) return Drawings.moon();
        if (n==1) return Drawings.forest();
        var image=new BufferedImage(600,460,BufferedImage.TYPE_INT_RGB);
        var g=image.createGraphics();
        g.setColor(new Color(n==2?0x49667c:n==3?0x26373e:0x9cdbed)); g.fillRect(0,0,600,460);
        if (n==2) {
            g.setColor(new Color(0xacc5d7));
            for(int i=0;i<120;i++) g.drawLine(i*71%600,i*43%460,i*71%600-6,i*43%460+19);
            g.setColor(new Color(0x17343f)); g.fillRect(0,377,600,83); g.fillRect(298,175,4,162);
            g.setColor(new Color(0xd05e40)); g.fillArc(155,104,290,184,0,180);
        } else if(n==3) {
            g.setColor(new Color(0xf4c879)); g.fillRect(165,76,270,300);
            g.setColor(new Color(0x4f3121)); g.fillRect(165,225,270,10);g.fillRect(297,76,10,300);
            g.fillRect(145,376,310,15);
        } else {
            g.setColor(new Color(0x699947));g.fillRect(0,180,600,280);g.setColor(Color.WHITE);
            g.drawOval(175,206,250,222);g.drawLine(300,180,300,460);g.fillOval(285,305,30,30);
        }
        g.dispose(); var out=new ByteArrayOutputStream(); ImageIO.write(image,"png",out);return out.toByteArray();
    }

    private long contribute(Page p,int n) throws Exception {
        var data=FormData.create().set("title",TITLES[n]).set("destination","public").set("requestId",UUID.randomUUID().toString())
            .set("image",new FilePayload("fixture.png","image/png",drawing(n)));
        var r=p.request().post(ORIGIN+"/api/contributions",RequestOptions.create().setHeader("X-World-Client","java-mvp").setMultipart(data));
        assertTrue(r.ok()); return JsonParser.parseString(r.text()).getAsJsonObject().get("artifactId").getAsLong();
    }
    private JsonObject request(String token,String path,String method,Object body,int expected) throws Exception {
        var b=HttpRequest.newBuilder(URI.create(ORIGIN+path)).timeout(Duration.ofSeconds(10))
            .header("Authorization","Bearer "+token).header("Content-Type","application/json");
        var r=agent.send(b.method(method,body==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(JSON.toJson(body))).build(),
            HttpResponse.BodyHandlers.ofString());
        assertEquals(expected,r.statusCode()); return JsonParser.parseString(r.body()).getAsJsonObject();
    }
    private String localContract(String token,List<Long> ids) throws Exception {
        var items=new ArrayList<Map<String,Object>>();
        for (int i:List.of(0,1,3)) items.add(Map.of("artifactId",ids.get(i),"caption",MOODS[i],"frame","walnut"));
        var saved=request(token,SHOWS,"POST",Map.of("requestId",UUID.randomUUID(),"title","末班车以后","intro","等车，穿过树林，回到家。","items",items),200);
        var next=request(token,SHOWS+"/"+saved.get("id"),"PATCH",Map.of("requestId",UUID.randomUUID(),"expectedVersion",1,
            "changes",List.of(Map.of("position",2,"artifactId",ids.get(2),"caption","雨还在下","frame","black"))),200);
        return ORIGIN+next.get("previewUrl").getAsString();
    }
    private String live(String root,String token,List<Long> ids) throws Exception {
        Path checkout=Path.of(root).toRealPath();
        var launch=new ProcessBuilder(checkout.resolve(".venv/Scripts/python.exe").toString(),"-B","-m","tools.meme_world_tool.live_acceptance","--synthetic-only")
            .directory(checkout.toFile()).redirectError(ProcessBuilder.Redirect.INHERIT);
        launch.environment().put("PYTHONUTF8","1");
        launch.environment().put("PYTHONPATH","src");
        var process=launch.start();
        try {
            // Short-lived delegation via stdin, never on a command line, file or in a model message.
            try (var input=process.outputWriter(StandardCharsets.UTF_8)) { input.write(JSON.toJson(Map.of("token",token,"ids",ids))); }
            assertTrue(process.waitFor(250,TimeUnit.SECONDS),"ZhaoXi lab deadline elapsed");
            assertEquals(0,process.exitValue(),"ZhaoXi lab failed");
            var lines=process.inputReader(StandardCharsets.UTF_8).lines().toList();
            return lines.stream().filter(s->s.matches("http://127\\.0\\.0\\.1:18012/walk\\.html\\?exhibition=[0-9]+"))
                .findFirst().orElseThrow();
        } finally { if(process.isAlive()) process.destroyForcibly(); }
    }
    @Test void ownerDelegatesAndOpensPrivatePreview() throws Exception {
        try(var pw=Playwright.create(); var browser=edge(pw)) {
            var p=browser.newPage(new Browser.NewPageOptions().setViewportSize(1440,920).setLocale("zh-CN"));
            var errors=new ArrayList<String>(); p.onPageError(errors::add);
            p.onDialog(Dialog::accept); p.setDefaultTimeout(16000);
            p.navigate(ORIGIN);p.click("#session");p.fill("#login-form [name=username]","curator");
            p.fill("#login-form [name=password]","gallery-a");p.click("#login-form .primary");
            p.waitForSelector("#identity:text-is('curator')");p.waitForFunction("!busy");
            for (String endpoint:List.of("holdings","collection","exhibitions")) assertEquals("[]",p.request().get(ORIGIN+"/api/"+endpoint).text());
            var ids=new ArrayList<Long>();
            for(int i=0;i<TITLES.length;i++) ids.add(contribute(p,i));
            p.click("[data-room=mine]");
            p.click("[data-desk-view=arrange]");
            for(int i=0;i<ids.size();i++) {
                var card=p.locator("#works article[data-id='"+ids.get(i)+"']"); card.locator(".curation-info summary").click();
                card.locator("[name=description]").fill(DESCRIPTIONS[i]);card.locator("[name=scene]").fill(SCENES[i]);
                card.locator("[name=mood]").fill(MOODS[i]);card.locator(".save-curation").click();
                card.locator(".save-curation:text-is('已保存')").waitFor();
            }
            p.click("#refresh");p.waitForFunction("!busy");
            assertEquals(MOODS[0],p.inputValue("#works article[data-id='"+ids.getFirst()+"'] [name=mood]"));
            p.click("[data-room=exhibitions]");p.waitForFunction("!busy");p.setViewportSize(375,812);
            p.click("#open-curation");p.waitForSelector("#curation-status:has-text('未授权')");
            assertFalse(p.isChecked("#curation-writable"));assertTrue(p.isDisabled("#curation-issue"));
            assertEquals(true,p.evalOnSelector("#curation-dialog","e=>e.scrollWidth<=e.clientWidth"));
            p.check("#curation-writable");p.check("#curation-confirm");p.click("#curation-issue");p.waitForSelector("#curation-token:visible");
            String token=p.inputValue("#curation-token"); assertTrue(token.matches("[a-f0-9]{64}"));
            p.click("#curation-dialog .close");assertTrue(p.inputValue("#curation-token").isEmpty());
            p.click("#open-curation");p.waitForSelector("#curation-status:has-text('可写')");assertTrue(p.isHidden("#curation-token"));
            p.click("#curation-dialog .close");p.setViewportSize(1440,920);
            String checkout=System.getenv("WORLD_LAB_ZHAOXI");
            String url=checkout==null||checkout.isBlank()?localContract(token,ids):live(checkout,token,ids);
            var page=request(token,SHOWS,"GET",null,200).getAsJsonArray("items");assertEquals(1,page.size());
            long id=page.get(0).getAsJsonObject().get("id").getAsLong(); String path=SHOWS+"/"+id;
            var result=request(token,path,"GET",null,200);assertEquals(2,result.get("version").getAsInt());
            assertFalse(result.get("published").getAsBoolean());assertEquals(ORIGIN+result.get("previewUrl").getAsString(),url);
            assertEquals(ids.get(2).longValue(),result.getAsJsonArray("items").get(1).getAsJsonObject().get("artifactId").getAsLong());
            var guest=browser.newPage();guest.navigate(url);guest.waitForSelector(".walk-empty h1:has-text('暂未开放')");
            p.click("#refresh");p.waitForFunction("!busy");
            var preview=p.locator("#works article[data-id='"+id+"'] .draft-preview");
            assertEquals(url,preview.evaluate("a=>a.href"));
            preview.click();p.waitForURL(url);
            p.waitForSelector("#room[data-style=atrium] canvas.free-view[data-loaded='3']");
            p.screenshot(new Page.ScreenshotOptions().setPath(Path.of("target","curation-walk.png")));
            p.click(".walk-identity a");p.waitForSelector("#wall article:nth-child(3)");
            p.screenshot(new Page.ScreenshotOptions().setFullPage(true).setPath(Path.of("target","curation-show.png")));
            p.click("#edit-exhibition");p.fill("#exhibition-form [name=title]","还没保存的手工编辑");
            request(token,path,"PATCH",Map.of("requestId",UUID.randomUUID(),"expectedVersion",2,"title","同步后的展名","changes",List.of()),200);
            p.click("#save-exhibition");p.waitForSelector("#message:has-text('展览已变化')");
            assertEquals("还没保存的手工编辑",p.inputValue("#exhibition-form [name=title]"));
            p.click("#reload-exhibition");p.waitForSelector("#exhibition-title:text-is('同步后的展名')");
            p.click("#back-exhibitions");p.waitForFunction("!busy");p.click("#open-curation");p.click("#curation-revoke");
            p.waitForSelector("#curation-status:has-text('已撤销')");request(token,SHOWS,"GET",null,401);
            assertTrue(errors.isEmpty(),errors.toString());
            System.out.println("PASS Edge "+browser.version()+": isolated 5 works, private v2, 3 WebGL textures, guest blocked, stale edit preserved, revoked");
        }
    }
}
