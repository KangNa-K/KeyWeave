# Shizuku instantiates this Binder service by reflection in a separate process.
-keep class com.knj.keyweave.bridge.KeyInjectionService {
    public <init>();
}
