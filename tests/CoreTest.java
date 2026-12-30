package org.jackboxcheck.availability.core;

import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public final class CoreTest {
    private static int assertions;
    private static void check(boolean condition,String name) {
        assertions++;
        if(!condition) throw new AssertionError(name);
    }
    private static Endpoint endpoint(String id) {
        for(Endpoint e:Endpoint.catalog()) if(e.id.equals(id)) return e;
        throw new AssertionError(id);
    }
    private static Sample success(int ms) { return new Sample(200,ms,ms+5,false,Sample.Failure.NONE); }
    private static Sample api(int ms) { return new Sample(404,ms,ms+5,true,Sample.Failure.NONE); }
    private static Stats stats(Endpoint.Probe p,Sample... samples) { return new Stats(p,Arrays.asList(samples),samples.length); }
    private static Result result(String id,Stats... stats) {
        EnumMap<Endpoint.Probe,Stats> m=new EnumMap<>(Endpoint.Probe.class);
        for(Stats s:stats)m.put(s.probe,s);
        return new Result(endpoint(id),m);
    }
    public static void main(String[] args) {
        List<Endpoint> catalog=Endpoint.catalog();
        Set<String> ids=new HashSet<>();
        for(Endpoint e:catalog) {
            check(ids.add(e.id),"unique service id");
            for(Endpoint.Probe p:e.probes) check(e.url(p).startsWith("https://"),"HTTPS only");
        }
        check(catalog.size()==15,"expected catalog size");
        check(Endpoint.Probe.ECAST.path.endsWith("/0000"),"invalid room code only");
        check(!success(20).accepted(Endpoint.Probe.ECAST),"HTML 200 is not API proof");
        check(api(20).accepted(Endpoint.Probe.ECAST),"JSON 404 expected");
        check(!new Sample(503,30,30,true,Sample.Failure.NONE).accepted(Endpoint.Probe.ECAST),"503 unhealthy");
        check(!Sample.failed(Sample.Failure.TLS).accepted(Endpoint.Probe.ROOT),"TLS failure");
        Stats a=stats(Endpoint.Probe.ROOT,success(20),success(40),success(100));
        check(a.p50==40 && a.p95==100 && a.max==100,"percentiles");
        check(a.totalP50==45,"total percentile");
        check(a.stable(),"all successful");
        Stats b=stats(Endpoint.Probe.ROOT,success(20),Sample.failed(Sample.Failure.TIMEOUT),success(30));
        check(b.p50==25 && b.good==2 && b.successPercent()==67 && b.score()>a.score(),"failure penalty");
        Stats empty=new Stats(Endpoint.Probe.ROOT,Collections.emptyList(),3);
        check(empty.good==0 && empty.p50==-1 && !empty.stable() && Double.isInfinite(empty.score()),"missing samples");
        Result wi=result("wi",stats(Endpoint.Probe.ROOT,success(100),success(120),success(130)));
        Result ru=result("ru",stats(Endpoint.Probe.ROOT,success(30),success(40),success(50)));
        Result klucva=result("klucva",stats(Endpoint.Probe.ROOT,success(30),success(40)),stats(Endpoint.Probe.ECAST,api(60),api(70)));
        Result fastFallback=result("rujackbox",stats(Endpoint.Probe.ROOT,success(10),success(10)),stats(Endpoint.Probe.ECAST,api(50),api(55)));
        Result port=result("klucva-port",stats(Endpoint.Probe.ROOT,success(10),success(10)),stats(Endpoint.Probe.ECAST,api(5),api(5)));
        Ranker.Choice choice=Ranker.choose(Arrays.asList(wi,ru,klucva,fastFallback,port));
        check(choice.backend.endpoint.id.equals("klucva") && choice.controller.endpoint.id.equals("wi"),"avoid churn near equal");
        check(choice.apiVerified,"API confidence");
        choice=Ranker.choose(Arrays.asList(ru,fastFallback,port));
        check(choice.backend.endpoint.id.equals("rujackbox") && choice.controller.endpoint.id.equals("ru"),"443 reserve");
        choice=Ranker.choose(Arrays.asList(wi,port));
        check(choice.portWarning,"port compatibility warning");
        choice=Ranker.choose(Arrays.asList(wi,result("klucva",stats(Endpoint.Probe.ROOT,success(30),success(40)))));
        check(choice.backend!=null&&!choice.apiVerified,"HTTP-only confidence");
        choice=Ranker.choose(Arrays.asList(wi,result("official-ecast",stats(Endpoint.Probe.ECAST,api(10),api(10)))));
        check(choice.backend==null,"official not silently chosen");
        check(ControllerPolicy.controllers(false).size()==4,"four Russian controllers");
        check(ControllerPolicy.controllers(true).size()==1,"official manual controller");
        check(ControllerPolicy.byId("website")==null && ControllerPolicy.byId("klucva-controller")==null &&
                ControllerPolicy.byId("whatif")==null && ControllerPolicy.byId("klucva")==null,"diagnostic only endpoints rejected");
        Endpoint fun=endpoint("wi");
        check(ControllerPolicy.trusted(fun,"https://jackbox.fun/room?code=ABCD"),"trusted same host");
        check(ControllerPolicy.trusted(fun,"https://JACKBOX.FUN:443/"),"canonical HTTPS port");
        for(String bad:new String[]{"http://jackbox.fun/","https://jackbox.fun.evil.test/","https://evil.test@jackbox.fun/",
                "https://jackbox.fun@evil.test/","https://jackbox.fun:444/","file:///tmp/test","content://example/test",
                "https://jackbox.fun./","javascript:alert(1)","https://jackbox.fun%2eevil.test/","https://jackbox.fun\\@evil.test/"}) {
            check(!ControllerPolicy.trusted(fun,bad),"blocked untrusted URL");
        }
        check(ControllerPolicy.trustedOrigin(fun,"https://jackbox.fun/"),"trusted permission origin");
        check(!ControllerPolicy.trustedOrigin(fun,"https://jackbox.fun/path") &&
                !ControllerPolicy.trustedOrigin(fun,"https://jackbox.fun/?a=b"),"origin only");
        check(!ControllerPolicy.safeExternal("intent://x")&&!ControllerPolicy.safeExternal("https://user@example.com"),"no external intent or credentials");
        check(Compatibility.status("rujackbox",endpoint("thebox"))==Compatibility.Status.UNKNOWN,"RuJackbox restrict unsupported controller");
        check(Compatibility.status("klucva-port",fun)==Compatibility.Status.UNKNOWN,"alternate port not assumed");
        check(Ranker.controllerFor(Arrays.asList(wi,ru),"klucva-port",false,null,null)==null,"no automatic alternative-port controller");
        check(Ranker.controllerFor(Arrays.asList(wi,ru),"rujackbox",false,"ru",null)==ru,"respect selected controller");
        check(Ranker.controllerFor(Arrays.asList(wi,ru),"rujackbox",false,null,"wi")==ru,"reserve excludes current");
        Result officialController=result("official-controller",stats(Endpoint.Probe.ROOT,success(50)));
        Result officialEcast=result("official-ecast",stats(Endpoint.Probe.ECAST,api(25),api(30)));
        Result officialBlobcast=result("official-blobcast",stats(Endpoint.Probe.BLOBCAST,api(35),api(40)));
        check(Ranker.controllerFor(Arrays.asList(wi,officialController),"official-ecast",true,null,null)==officialController,"official room stays official");
        check(Ranker.controllerFor(Arrays.asList(wi,officialController),"official-ecast",false,null,null)==null,"do not recommend incompatible language");
        Ranker.Choice officialPair=Ranker.officialChoice(Arrays.asList(wi,officialController,officialEcast,officialBlobcast));
        check(officialPair.backend==officialEcast && officialPair.controller==officialController && officialPair.apiVerified,"official ecast pair preferred");
        Ranker.Choice officialNoCtrl=Ranker.officialChoice(Arrays.asList(wi,officialEcast));
        check(officialNoCtrl.backend==null && officialNoCtrl.controller==null,"official never paired with Russian controller");
        Ranker.Choice officialFallback=Ranker.officialChoice(Arrays.asList(officialController,officialBlobcast));
        check(officialFallback.backend==officialBlobcast && officialFallback.controller==officialController,"official blobcast fallback");
        RecoveryPolicy recovery=new RecoveryPolicy();
        check(recovery.temporaryInitialError(100)==1000,"first retry delay");
        check(recovery.temporaryInitialError(101)==-1 && !recovery.takeRetry(1099) && recovery.takeRetry(1100),"retry coalesced and scheduled");
        check(recovery.temporaryInitialError(2000)==3000 && recovery.takeRetry(5000),"second retry delay");
        check(recovery.temporaryInitialError(6000)==-1,"bounded retries");
        recovery=new RecoveryPolicy();
        recovery.temporaryInitialError(0); recovery.documentVisible();
        check(!recovery.takeRetry(2000) && recovery.temporaryInitialError(2000)==-1 && !recovery.mayOfferReserve(),"no reload/switch after visible document");
        recovery=new RecoveryPolicy();recovery.interaction();
        check(!recovery.canAutoRetry() && !recovery.mayOfferReserve(),"no retry after input");
        recovery=new RecoveryPolicy();recovery.terminalError();
        check(recovery.temporaryInitialError(0)==-1,"no retry on TLS/403/429");
        recovery=new RecoveryPolicy();recovery.temporaryInitialError(0);recovery.network(false,100);
        check(!recovery.takeRetry(2000) && !recovery.online(),"disconnect cancels scheduled retry");
        check(recovery.network(true,3000) && !recovery.recoveryReminderDue(10999) && recovery.recoveryReminderDue(11000),"network restoration reminder only");
        check(!recovery.takeRetry(11000),"network return never reloads automatically");
        AtomicInteger calls=new AtomicInteger();
        Scanner scanner=new Scanner((e,p,t)->{calls.incrementAndGet();return p==Endpoint.Probe.ROOT?success(10):api(20);});
        List<Result> all=scanner.scan(Arrays.asList(endpoint("wi"),endpoint("klucva")),3,100,1000,(r,d,n)->{});
        check(all.size()==2 && calls.get()==12,"parallel scan sample count");
        check(all.get(1).apiStable(),"API collected");
        Scanner timed=new Scanner((e,p,t)->{
            try{Thread.sleep(150);}catch(InterruptedException ex){Thread.currentThread().interrupt();}
            return success(150);
        });
        long start=System.nanoTime();
        List<Result> partial=timed.scan(Arrays.asList(endpoint("wi")),3,100,20,(r,d,n)->{});
        check(TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start)<500,"global deadline");
        check(partial.size()==1 && partial.get(0).root().good==0,"missing probes not successes");
        Scanner cancelled=new Scanner((e,p,t)->success(10));
        cancelled.cancel();
        check(cancelled.scan(Arrays.asList(endpoint("wi")),3,100,100,(r,d,n)->{}).isEmpty(),"cancelled state");
        System.out.println("PASS "+assertions+" core assertions");
    }
}
