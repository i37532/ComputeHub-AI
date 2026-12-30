package com.computehub.tools;

import com.computehub.agent.*;
import com.computehub.config.ComputeHubProperties;
import com.computehub.memory.TieredMemoryService;
import com.computehub.rag.*;
import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.*;
import java.net.URI;
import java.net.HttpURLConnection;
import java.nio.file.*;

import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Fixed searchTools stage, followed by one production gateway decision. No business tool is executed. */
class LiveToolRoutingTest {
    final ObjectMapper json = new ObjectMapper();

    static final String MODEL = "glm-4-plus";

    JsonNode post(String path, Object body) {
        try {
            var connection = (HttpURLConnection) URI.create("https://open.bigmodel.cn/api/paas/v4/"+path).toURL().openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(12000);
            connection.setReadTimeout(60000);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type","application/json");
            connection.setRequestProperty("Authorization","Bearer "+System.getenv("COMPUTEHUB_EVAL_KEY"));
            byte[] payload = json.writeValueAsBytes(body);
            connection.setFixedLengthStreamingMode(payload.length);
            try(var out = connection.getOutputStream()){out.write(payload);}
            int status=connection.getResponseCode();
            if(status!=200) {
                String code="";
                try(var err=connection.getErrorStream()){
                    if(err!=null) code=json.readTree(err).at("/error/code").asText("").replaceAll("[^0-9]","");
                } catch(java.io.IOException ignored){}
                throw new IllegalStateException(path+" HTTP "+status+" provider code "+code);
            }
            try(var in=connection.getInputStream()){return json.readTree(in);}
        } catch (java.io.IOException ex) {
            throw new IllegalStateException(path+" "+ex.getClass().getSimpleName());
        }
    }

    @Test @EnabledIfEnvironmentVariable(named="COMPUTEHUB_LIVE_EVAL",matches="1")
    void live() throws Exception {
        assertFalse(System.getenv().getOrDefault("COMPUTEHUB_EVAL_KEY","").isBlank());

        EmbeddingClient embedding = new EmbeddingClient() {
            public int dimensions(){return 256;}
            public float[] embed(String text) {
                var arr = post("embeddings",Map.of("model","embedding-3","input",text,"dimensions",256))
                    .at("/data/0/embedding");
                assertEquals(256,arr.size());
                return json.convertValue(arr,float[].class);
            }
        };
        ChatModel model = prompt -> {
            var messages = prompt.getInstructions().stream().map(m -> Map.of(
                "role",m.getMessageType().getValue(),"content",m.getText())).toList();
            var result = post("chat/completions",Map.of("model",MODEL,"temperature",0.1,
                "max_tokens",512,"messages",messages));
            String content = result.at("/choices/0/message/content").asText("");
            return new ChatResponse(List.of(new Generation(new AssistantMessage(content))));
        };
        evaluate(embedding,model,true);
    }

    @Test void offlinePipelineCheck() throws Exception {
        ChatModel stub = p -> new ChatResponse(List.of(new Generation(
            new AssistantMessage("{\"toolName\":\"searchTools\",\"toolArgs\":{}}"))));
        evaluate(new DeterministicHybridEmbeddingClient(),stub,false);
    }

    void evaluate(EmbeddingClient emb, ChatModel model, boolean live) throws Exception {
        var props = new ComputeHubProperties();
        var registry = new FinOpsToolRegistry(new HybridPolicyRetriever(emb,new InMemoryHybridPolicyStore(),
            new QueryRewriter(),props),new TieredMemoryService(props),json);
        registry.init();
        var router = new DynamicToolRouter(registry,emb,props);
        var gateway = new SpringAiLlmGateway(model,json);
        var cases = ToolRoutingBenchmarkTest.cases();
        assertEquals(40,cases.size());
        assertEquals(32,registry.getExtensionTools().size());
        var rows = new ArrayList<Map<String,Object>>();
        int first=0, four=0, correct=0;
        Path dir = live ? Files.createDirectories(Path.of("target","glm-eval-"+System.currentTimeMillis())) : null;
        if(live) System.out.println("GLM evaluation: "+dir);
        router.buildIndex();
        for (var c : cases) {
            var recalled = router.searchTools(c.query(),4);
            var names = recalled.stream().map(FinOpsTool::getName).toList();
            int rank = names.indexOf(c.expectedTool())+1;
            if(rank==1) first++;
            if(rank>0) four++;
            var ctx = AgentContext.builder().sessionId("evaluation-"+rows.size()).tenantId("tenant-eval")
                .userQuery(c.query()).build();
            registry.getCoreTools().forEach(t->ctx.getActiveTools().put(t.getName(),t));
            recalled.forEach(t->ctx.getActiveTools().put(t.getName(),t));
            var summary = recalled.stream().map(t->Map.of("name",t.getName(),"category",t.getCategory(),
                "description",t.getDescription())).toList();
            ctx.getSteps().add(AgentStep.builder().index(1).actionName("searchTools")
                .actionArgs(Map.of("query",c.query())).observation(json.writeValueAsString(
                    Map.of("recalledCount",summary.size(),"mountedTools",summary))).build());
            var decision = gateway.decide(ctx);
            String choice = decision.isFinal() ? "(answer)" : Objects.toString(decision.getToolName(),"(missing)");
            boolean hit = rank>0 && choice.equals(c.expectedTool());
            if(hit) correct++;
            rows.add(Map.of("query",c.query(),"expected",c.expectedTool(),"top4",names,
                "rankOrZero",rank,"selected",choice,"correct",hit));
            if(live) {
                json.writerWithDefaultPrettyPrinter().writeValue(dir.resolve("results.json").toFile(),
                    Map.of("model",MODEL,"embedding","embedding-3","completed",rows.size(),"total",40,
                    "retrievalTop1Hits",first,"retrievalTop4Hits",four,"selectionHits",correct,"rows",rows));
                System.out.println("GLM completed "+rows.size()+"/40");
            }
        }
        if(!live) {assertEquals(0,correct); assertTrue(four>=36);return;}
        System.out.printf(Locale.ROOT,"GLM 40 cases: retrieval Top1 %.1f%% Top4 %.1f%% selection %.1f%%%n",
            first*2.5,four*2.5,correct*2.5);
    }
}
