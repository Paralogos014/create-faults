package dev.createfaults.balancestudy;

import com.google.gson.*;
import dev.createfaults.core.*;
import java.nio.file.*;
import java.io.*;
import java.util.*;
import java.util.function.DoubleSupplier;
import java.util.zip.*;

/** Offline analysis using the production wear engine and actual bundled material/process profiles. */
public final class BalanceStudy {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    public static void main(String[] args) throws Exception {
        Path data=Path.of(args[0]), output=Path.of(args[1]); Files.createDirectories(output);
        var policies = new LinkedHashMap<String,WearPolicy>();
        policies.put("default", WearPolicy.DEFAULT);
        policies.put("low-maintenance-candidate", new WearPolicy(.01,1,.2,.6,1.0/1200,1.0/180,1200));
        var lifetimes = new ArrayList<Object>();
        try(var csv=Files.newBufferedWriter(output.resolve("lifetime.csv"))) {
            csv.write("material,process,rpm,maximum,robustness,hours_to_half,hours_to_critical,hours_to_zero,idle_hours_to_zero\n");
            for(String material:List.of("iron","brass","copper","wood")) {
                var m=JsonParser.parseString(Files.readString(data.resolve("create_faults/fault_profiles/"+material+".json"))).getAsJsonObject();
                for(String process:List.of("standard","precision")) {
                    var p=JsonParser.parseString(Files.readString(data.resolve("create_faults/fault_profiles/"+process+".json"))).getAsJsonObject();
                    double maximum=m.get("durability").getAsDouble()*p.get("durability_multiplier").getAsDouble();
                    double robustness=m.get("robustness").getAsDouble()*p.get("robustness_multiplier").getAsDouble();
                    for(int rpm:new int[]{32,64,128,256}) {
                        double hours=maximum/(WearPolicy.DEFAULT.passivePerSecond()+WearPolicy.DEFAULT.workingPerSecond()*Math.min(8,rpm/64.0)/robustness)/3600;
                        var row=Map.of("material",material,"process",process,"rpm",rpm,"maximum",maximum,"robustness",robustness,"hoursToHalf",hours*.5,"hoursToCritical",hours*.8,"hoursToZero",hours,"idleHoursToZero",maximum/.01/3600);
                        lifetimes.add(row);
                        csv.write(String.format(Locale.ROOT,"%s,%s,%d,%.3f,%.4f,%.4f,%.4f,%.4f,%.4f%n",material,process,rpm,maximum,robustness,hours*.5,hours*.8,hours,maximum/.01/3600));
                    }
                }
            }
        }
        var failureRows = new ArrayList<Object>();
        try(var csv=Files.newBufferedWriter(output.resolve("maintenance.csv"))) {
            csv.write("policy,ratio,unprotected_mean_seconds,grace_seconds,expected_repairs_per_hour,simulated_mean_repairs,p10_repairs,p90_repairs,mean_downtime_percent,rejam_within_30_seconds_after_repair\n");
            for(var entry:policies.entrySet()) for(double ratio:new double[]{.2,.1,.02}) {
                var p=entry.getValue();
                double rate=p.minFailureRate()+(1-ratio/p.criticalRatio())*(p.maxFailureRate()-p.minFailureRate());
                double wait=1/(-Math.expm1(-rate/20))/20, grace=p.repairGraceTicks()/20.0;
                double expected=3600/(wait+grace+5);
                var fixed=new WearPolicy(0,0,p.criticalRatio(),p.minimumEfficiency(),p.minFailureRate(),p.maxFailureRate(),p.repairGraceTicks());
                int[] failures=new int[64]; double downtime=0;
                for(int trial=0;trial<64;trial++) {
                    var state=new MachineState(72000,72000*ratio,1,false,0);
                    DoubleSupplier rng=new SplittableRandom(20261107L+trial)::nextDouble;
                    int repair=0;
                    for(int tick=0;tick<72000;tick++) {
                        boolean wasJammed=state.jammed();
                        if(wasJammed) {downtime++;if(--repair==0 && !state.repair(fixed)) throw new AssertionError("Repair failed");}
                        WearEngine.tick(state,fixed,true,1,rng);
                        if(!wasJammed && state.jammed()) {failures[trial]++; repair=100;}
                    }
                }
                Arrays.sort(failures); double mean=Arrays.stream(failures).average().orElseThrow();
                if(Math.abs(mean-expected)>Math.max(1,expected*.15)) throw new AssertionError("Simulation disagrees with renewal estimate");
                double within30=-Math.expm1(-rate*Math.max(0,30-grace));
                var row=Map.of("policy",entry.getKey(),"ratio",ratio,"unprotectedMeanSeconds",wait,"graceSeconds",grace,"expectedRepairsPerHour",expected,"simulatedMeanRepairs",mean,"p10Repairs",failures[6],"p90Repairs",failures[57],"meanDowntimePercent",downtime/(64*72000)*100,"rejamWithin30SecondsAfterRepair",within30);
                failureRows.add(row);
                csv.write(String.format(Locale.ROOT,"%s,%.2f,%.4f,%.2f,%.4f,%.4f,%d,%d,%.4f,%.6f%n",entry.getKey(),ratio,wait,grace,expected,mean,failures[6],failures[57],downtime/(64*72000)*100,within30));
            }
        }
        var candidate=policies.get("low-maintenance-candidate");
        var files=new TreeMap<String,String>();
        files.put("pack.mcmeta", "{\"pack\":{\"pack_format\":48,\"description\":\"Create Faults: low maintenance playtest preset (new machines only)\"}}");
        try(var paths=Files.walk(data)) {
            for(var path:paths.filter(p->p.toString().endsWith(".json")&&p.toString().contains("fault_profiles")).toList()) {
                var json=JsonParser.parseString(Files.readString(path)).getAsJsonObject();
                if(!json.get("kind").getAsString().equals("machine")) continue;
                tune(json,candidate); files.put("data/"+data.relativize(path).toString().replace('\\','/'),GSON.toJson(json));
            }
        }
        var fallback=new JsonObject(); fallback.addProperty("kind","machine"); tune(fallback,candidate);
        files.put("data/create_faults/fault_profiles/default.json",GSON.toJson(fallback));
        try(var zip=new ZipOutputStream(Files.newOutputStream(output.resolve("create-faults-low-maintenance-candidate.zip")))) {
            for(var entry:files.entrySet()){zip.putNextEntry(new ZipEntry(entry.getKey()));zip.write(entry.getValue().getBytes(java.nio.charset.StandardCharsets.UTF_8));zip.closeEntry();}
        }
        var result=new LinkedHashMap<String,Object>(); result.put("passed",true);result.put("lifetimeScenarios",lifetimes);result.put("maintenanceScenarios",failureRows);result.put("trialsPerMaintenanceScenario",64);result.put("simulatedHoursPerTrial",1);result.put("repairDelaySeconds",5);result.put("candidateMachineProfiles",files.size()-1);
        result.put("scope","Lifetime assumes uninterrupted operating time at theoretical RPM without jams. Monte Carlo holds durability ratio fixed with zero wear to isolate repair frequency; not human playtime. Precision material combinations beyond the iron press are theoretical, not shipped recipes.");
        Files.writeString(output.resolve("result.json"),GSON.toJson(result));
        System.out.println("FAULTS_BALANCE_STUDY_PASSED lifetimeCases="+lifetimes.size()+" maintenanceCases="+failureRows.size()+" trials=64");
    }
    private static void tune(JsonObject json,WearPolicy p){json.addProperty("min_failure_rate",p.minFailureRate());json.addProperty("max_failure_rate",p.maxFailureRate());json.addProperty("repair_grace_ticks",p.repairGraceTicks());}
}
