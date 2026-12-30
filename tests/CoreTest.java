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
