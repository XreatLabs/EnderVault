package com.plugin.endervaults;

import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** Runs work on the thread that owns a player: the main thread, or the player's region on Folia. */
final class Tasks {

    static final boolean FOLIA = exists("io.papermc.paper.threadedregions.RegionizedServer");

    private static Method getEntityScheduler, entityRunDelayed, getGlobalScheduler, globalRunAtFixedRate, globalRun;

    static {
        if (FOLIA) {
            try {
                String pkg = "io.papermc.paper.threadedregions.scheduler.";
                getEntityScheduler = Entity.class.getMethod("getScheduler");
                entityRunDelayed = Class.forName(pkg + "EntityScheduler")
                        .getMethod("runDelayed", Plugin.class, Consumer.class, Runnable.class, long.class);
                globalRun = Class.forName(pkg + "GlobalRegionScheduler").getMethod("run", Plugin.class, Consumer.class);
                getGlobalScheduler = Bukkit.class.getMethod("getGlobalRegionScheduler");
                globalRunAtFixedRate = Class.forName(pkg + "GlobalRegionScheduler")
                        .getMethod("runAtFixedRate", Plugin.class, Consumer.class, long.class, long.class);
            } catch (ReflectiveOperationException e) {
                throw new ExceptionInInitializerError(e);
            }
        }
    }

    private Tasks() {}

    /** Runs on the next tick. Skipped if the player leaves first. */
    static void run(Plugin plugin, Player player, Runnable task) {
        run(plugin, player, task, () -> {});
    }

    /** Continues on the player's thread, immediately if the result is already there. */
    static <T> void then(Plugin plugin, Player player, CompletableFuture<T> future, BiConsumer<T, Throwable> action, Consumer<T> gone) {
        if (future.isDone()) future.whenComplete(action);
        else future.whenComplete((value, error) -> run(plugin, player, () -> action.accept(value, error), () -> gone.accept(value)));
    }

    /** Runs on the main thread, or the global region on Folia. */
    static void global(Plugin plugin, Runnable task) {
        if (!plugin.isEnabled()) return;
        if (FOLIA) {
            Consumer<Object> body = ignored -> task.run();
            invoke(globalRun, invoke(getGlobalScheduler, null), plugin, body);
        } else {
            Bukkit.getScheduler().runTask(plugin, task);
        }
    }

    /** @param gone runs instead, on any thread, if the player leaves first */
    static void run(Plugin plugin, Player player, Runnable task, Runnable gone) {
        if (!plugin.isEnabled()) {
            gone.run();
            return;
        }
        if (FOLIA) {
            Consumer<Object> body = ignored -> task.run();
            if (invoke(entityRunDelayed, invoke(getEntityScheduler, player), plugin, body, gone, 1L) == null) gone.run();
        } else {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (player.isOnline()) task.run();
                else gone.run();
            }, 1L);
        }
    }

    static void repeat(Plugin plugin, Runnable task, long periodTicks) {
        if (FOLIA) {
            Consumer<Object> body = ignored -> task.run();
            invoke(globalRunAtFixedRate, invoke(getGlobalScheduler, null), plugin, body, periodTicks, periodTicks);
        } else {
            Bukkit.getScheduler().runTaskTimer(plugin, task, periodTicks, periodTicks);
        }
    }

    private static Object invoke(Method method, Object target, Object... args) {
        try {
            return method.invoke(target, args);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Folia scheduler call failed", e);
        }
    }

    private static boolean exists(String className) {
        try {
            Class.forName(className);
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }
}
