package com.jaber.fastcopy;

import java.io.*;
import java.util.List;

/** A file or folder, on the phone or on the external drive. */
interface Node {
    String id();
    String name();
    boolean isDir();
    long size();
    long time();
    List<Node> list() throws IOException;
    Node mkdir(String name) throws IOException;
    Node createFile(String name) throws IOException;
    Node rename(String name) throws IOException;
    void delete() throws IOException;
    void setTime(long t);
    /** The name as this storage will really save it. */
    String clean(String name);
    FileInputStream openRead() throws IOException;
    FileOutputStream openWrite() throws IOException;
}
