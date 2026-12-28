package com.applemusichud;

import java.lang.reflect.Method;
import java.util.logging.Level;

/**
 * Zero-dependency logger facade compatible with Java 8+ across Minecraft 1.16.5 (Log4j2)
 * through 26.1.2 (SLF4J 2.x).
 */
public final class ModLog {
    private final Object delegate;
    private final Method infoMethod;
    private final Method warnMethod;
    private final Method warnThrowableMethod;
    private final Method debugMethod;
    private final Method debugThrowableMethod;
    private final java.util.logging.Logger julFallback;

    private ModLog(
        Object delegate,
        Method infoMethod,
        Method warnMethod,
        Method warnThrowableMethod,
        Method debugMethod,
        Method debugThrowableMethod,
        java.util.logging.Logger julFallback
    ) {
        this.delegate = delegate;
        this.infoMethod = infoMethod;
        this.warnMethod = warnMethod;
        this.warnThrowableMethod = warnThrowableMethod;
        this.debugMethod = debugMethod;
        this.debugThrowableMethod = debugThrowableMethod;
        this.julFallback = julFallback;
    }

    public static ModLog get(String name) {
        ModLog slf4j = tryReflect(
            "org.slf4j.LoggerFactory",
            "getLogger",
            "org.slf4j.Logger",
            name
        );
        if (slf4j != null) {
            return slf4j;
        }
        ModLog log4j = tryReflect(
            "org.apache.logging.log4j.LogManager",
            "getLogger",
            "org.apache.logging.log4j.Logger",
            name
        );
        if (log4j != null) {
            return log4j;
        }
        return new ModLog(null, null, null, null, null, null, java.util.logging.Logger.getLogger(name));
    }

    private static ModLog tryReflect(String factoryClassName, String factoryMethodName, String loggerInterfaceName, String name) {
        try {
            Class<?> factoryClass = Class.forName(factoryClassName);
            Method factoryMethod = factoryClass.getMethod(factoryMethodName, String.class);
            Object logger = factoryMethod.invoke(null, name);
            if (logger == null) {
                return null;
            }
            Class<?> loggerInterface = Class.forName(loggerInterfaceName);
            return new ModLog(
                logger,
                loggerInterface.getMethod("info", String.class),
                loggerInterface.getMethod("warn", String.class),
                loggerInterface.getMethod("warn", String.class, Throwable.class),
                loggerInterface.getMethod("debug", String.class),
                loggerInterface.getMethod("debug", String.class, Throwable.class),
                null
            );
        } catch (Throwable ignored) {
            return null;
        }
    }

    public void info(String pattern, Object... args) {
        Formatted fmt = format(pattern, args);
        if (delegate != null && infoMethod != null) {
            try {
                infoMethod.invoke(delegate, fmt.message);
                return;
            } catch (Throwable ignored) {
            }
        }
        if (julFallback != null) {
            julFallback.log(Level.INFO, fmt.message, fmt.throwable);
        }
    }

    public void warn(String pattern, Object... args) {
        Formatted fmt = format(pattern, args);
        if (delegate != null) {
            try {
                if (fmt.throwable != null && warnThrowableMethod != null) {
                    warnThrowableMethod.invoke(delegate, fmt.message, fmt.throwable);
                    return;
                }
                if (warnMethod != null) {
                    warnMethod.invoke(delegate, fmt.message);
                    return;
                }
            } catch (Throwable ignored) {
            }
        }
        if (julFallback != null) {
            julFallback.log(Level.WARNING, fmt.message, fmt.throwable);
        }
    }

    public void debug(String pattern, Object... args) {
        Formatted fmt = format(pattern, args);
        if (delegate != null) {
            try {
                if (fmt.throwable != null && debugThrowableMethod != null) {
                    debugThrowableMethod.invoke(delegate, fmt.message, fmt.throwable);
                    return;
                }
                if (debugMethod != null) {
                    debugMethod.invoke(delegate, fmt.message);
                    return;
                }
            } catch (Throwable ignored) {
            }
        }
        if (julFallback != null) {
            julFallback.log(Level.FINE, fmt.message, fmt.throwable);
        }
    }

    private static final class Formatted {
        final String message;
        final Throwable throwable;

        Formatted(String message, Throwable throwable) {
            this.message = message;
            this.throwable = throwable;
        }
    }

    private static Formatted format(String pattern, Object... args) {
        if (pattern == null) {
            Throwable t = (args != null && args.length > 0 && args[args.length - 1] instanceof Throwable)
                ? (Throwable) args[args.length - 1]
                : null;
            return new Formatted("null", t);
        }
        if (args == null || args.length == 0) {
            return new Formatted(pattern, null);
        }
        int placeholders = 0;
        int idx = 0;
        while ((idx = pattern.indexOf("{}", idx)) >= 0) {
            placeholders++;
            idx += 2;
        }
        Throwable throwable = null;
        int limit = args.length;
        if (args[args.length - 1] instanceof Throwable && placeholders < args.length) {
            throwable = (Throwable) args[args.length - 1];
            limit = args.length - 1;
        }
        if (placeholders == 0 || limit == 0) {
            return new Formatted(pattern, throwable);
        }
        StringBuilder sb = new StringBuilder(pattern.length() + 32);
        int argIdx = 0;
        int pos = 0;
        while (argIdx < limit) {
            int next = pattern.indexOf("{}", pos);
            if (next < 0) {
                break;
            }
            sb.append(pattern, pos, next);
            sb.append(args[argIdx++]);
            pos = next + 2;
        }
        sb.append(pattern, pos, pattern.length());
        return new Formatted(sb.toString(), throwable);
    }
}
