package dev.example.worldcore.api;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.function.BiFunction;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.bukkit.Server;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;

/** A plugin named Test, for the helpers that log a problem and disable it. */
final class FakePlugin {

    private FakePlugin() {
    }

    /**
     * @param logged receives every message
     * @param disabled receives every plugin that is disabled
     */
    static Plugin create(List<String> logged, List<Object> disabled) {
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override
            public void publish(LogRecord record) {
                logged.add(record.getMessage());
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        });
        PluginManager manager = fake(PluginManager.class, (method, args) ->
                method.equals("disablePlugin") ? disabled.add(args[0]) : null);
        Server server = fake(Server.class, (method, args) -> manager);
        return fake(Plugin.class, (method, args) -> switch (method) {
            case "getLogger" -> logger;
            case "getName" -> "Test";
            case "getServer" -> server;
            default -> throw new AssertionError(method);
        });
    }

    private static <T> T fake(Class<T> type, BiFunction<String, Object[], Object> answer) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type},
                (proxy, method, args) -> switch (method.getName()) {
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "toString" -> type.getSimpleName();
                    case "disablePlugin" -> {
                        answer.apply(method.getName(), args);
                        yield null;
                    }
                    default -> answer.apply(method.getName(), args);
                }));
    }
}
