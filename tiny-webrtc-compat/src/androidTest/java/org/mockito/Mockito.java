package org.mockito;

import java.lang.reflect.Proxy;

/** Stands in for Mockito, of which Google's tests only want observers that do nothing, so that their files can stay as they are */
public class Mockito {
  /** An object of the interface {@code type} whose methods do nothing; they have to return nothing too */
  public static <T> T mock(Class<T> type) {
    return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (proxy, method, arguments) -> null));
  }
}
