package vium.engine;

import com.cefrium.CefriumBrowser;
import java.util.function.Consumer;
import org.json.JSONException;
import org.json.JSONObject;

final class FormsWorld implements PageTools.Runner {
    private final CefriumBrowser browser;
    private int generation;
    private int context;

    FormsWorld(CefriumBrowser browser) {
        this.browser = browser;
    }

    void reset() {
        generation++;
        context = 0;
    }

    boolean owns(JSONObject event) {
        return context > 0 && context == event.optInt("executionContextId");
    }

    void open(String url, PageTools tools) {
        reset();
        int page = generation;
        browser.executeDevToolsMethod("Page.getFrameTree","{}",(success,tree) -> {
            if (!success || page != generation || tree == null) return;
            try {
                var frame = new JSONObject(tree).getJSONObject("frameTree").getJSONObject("frame");
                var options = new JSONObject().put("frameId",frame.getString("id"))
                        .put("worldName","vium.forms");
                browser.executeDevToolsMethod("Page.createIsolatedWorld",options.toString(),(created,world) -> {
                    if (!created || page != generation || world == null) return;
                    try {
                        context = new JSONObject(world).getInt("executionContextId");
                        if (context > 0 && url.equals(browser.getUrl())) tools.attach(url);
                    } catch (JSONException ignored) {}
                });
            } catch (JSONException ignored) {}
        });
    }

    @Override public void run(String script, Consumer<String> reply) {
        if (context <= 0) {
            reply.accept(null);
            return;
        }
        int page = generation;
        String args = "{\"contextId\":"+context+",\"returnByValue\":true,\"expression\":"+JSONObject.quote(script)+"}";
        browser.executeDevToolsMethod("Runtime.evaluate",args,(success,body) -> {
            if (!success || body == null || generation != page) {
                reply.accept(null);
                return;
            }
            Object value = null;
            try {
                var response = new JSONObject(body);
                if (!response.has("exceptionDetails")) value = response.getJSONObject("result").opt("value");
            } catch (JSONException ignored) {}
            reply.accept(value instanceof String text ? JSONObject.quote(text) : String.valueOf(value));
        });
    }
}
