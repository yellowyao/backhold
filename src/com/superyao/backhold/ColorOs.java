package com.superyao.backhold;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.ConcurrentHashMap;

/** 按实际类型缓存 ColorOS 手势与任务组件的成员，触摸过程中不重复查找。 */
final class ColorOs {
    private ColorOs() {}

    private static final ClassValue<ConcurrentHashMap<String, Field>> FIELDS = new ClassValue<ConcurrentHashMap<String, Field>>() {
        @Override protected ConcurrentHashMap<String, Field> computeValue(Class<?> type) { return new ConcurrentHashMap<>(); }
    };

    static Object field(Object receiver, String name) {
        Class<?> type = receiver.getClass();
        ConcurrentHashMap<String, Field> cache = FIELDS.get(type);
        Field field = cache.get(name);
        if (field == null) {
            for (Class<?> cls = type; cls != null; cls = cls.getSuperclass()) {
                try { field = cls.getDeclaredField(name); break; }
                catch (NoSuchFieldException ignored) { /* 字段可能定义在父类。 */ }
            }
            if (field == null) throw new IllegalStateException(type.getName() + "." + name);
            field.setAccessible(true);
            cache.put(name, field);
        }
        try { return field.get(receiver); }
        catch (IllegalAccessException e) { throw new IllegalStateException(e); }
    }

    static final class Call extends ClassValue<Method> {
        private final String name;
        private final Class<?>[] parameters;

        Call(String name, Class<?>... parameters) { this.name = name; this.parameters = parameters; }

        @Override protected Method computeValue(Class<?> type) {
            for (Class<?> cls = type; cls != null; cls = cls.getSuperclass()) {
                try {
                    Method method = cls.getDeclaredMethod(name, parameters);
                    method.setAccessible(true);
                    return method;
                } catch (NoSuchMethodException ignored) { /* 继续查找继承的方法。 */ }
            }
            throw new IllegalStateException(type.getName() + "." + name);
        }

        Object on(Object receiver, Object... args) {
            Class<?> type = receiver instanceof Class<?> ? (Class<?>) receiver : receiver.getClass();
            try { return get(type).invoke(receiver, args); }
            catch (ReflectiveOperationException e) { throw new IllegalStateException(type.getName() + "." + name, e); }
        }
    }
}
