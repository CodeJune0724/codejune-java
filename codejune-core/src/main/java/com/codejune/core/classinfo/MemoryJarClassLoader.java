package com.codejune.core.classinfo;

import com.codejune.core.BaseException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.*;
import java.util.*;
import java.util.jar.JarEntry;
import java.util.jar.JarInputStream;

/**
 * MemoryJarClassLoader
 *
 * @author ZJ
 * */
public class MemoryJarClassLoader extends ClassLoader {

    private final Map<String, byte[]> entries = new HashMap<>();

    public MemoryJarClassLoader(byte[] jarBytes, ClassLoader parent) throws IOException {
        super(parent);
        try (JarInputStream jin = new JarInputStream(new ByteArrayInputStream(jarBytes))) {
            JarEntry entry;
            while ((entry = jin.getNextJarEntry()) != null) {
                if (!entry.isDirectory()) {
                    this.entries.put(entry.getName(), jin.readAllBytes());
                }
            }
        }
    }

    @Override
    protected Class<?> findClass(String name) throws ClassNotFoundException {
        byte[] bytes = this.entries.get(name.replace('.', '/') + ".class");
        if (bytes == null) {
            throw new ClassNotFoundException(name);
        }
        return defineClass(name, bytes, 0, bytes.length);
    }

    @Override
    protected URL findResource(String name) {
        byte[] bytes = this.entries.get(name);
        if (bytes == null) return null;
        try {
            URI uri = URI.create("memory:/" + name);
            return URL.of(uri, new URLStreamHandler() {
                @Override
                protected URLConnection openConnection(URL u) {
                    return new URLConnection(u) {
                        @Override public void connect() { }
                        @Override public InputStream getInputStream() {
                            return new ByteArrayInputStream(bytes);
                        }
                    };
                }
            });
        } catch (Exception e) {
            throw new BaseException(e);
        }
    }

    @Override
    protected Enumeration<URL> findResources(String name) {
        URL url = findResource(name);
        return url == null ? Collections.emptyEnumeration() : Collections.enumeration(List.of(url));
    }

}