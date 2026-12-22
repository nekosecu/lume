package android.util;

import java.io.Closeable;
import java.io.IOException;
import java.io.Reader;

/** Stand-in for Android's reader, backed by Gson's, which was written from the same code. */
public class JsonReader implements Closeable {
    private final com.google.gson.stream.JsonReader in;
    public JsonReader(Reader in) { this.in = new com.google.gson.stream.JsonReader(in); }
    public void beginArray() throws IOException { in.beginArray(); }
    public void endArray() throws IOException { in.endArray(); }
    public void beginObject() throws IOException { in.beginObject(); }
    public void endObject() throws IOException { in.endObject(); }
    public boolean hasNext() throws IOException { return in.hasNext(); }
    public JsonToken peek() throws IOException { return JsonToken.valueOf(in.peek().name()); }
    public String nextName() throws IOException { return in.nextName(); }
    public String nextString() throws IOException { return in.nextString(); }
    public void skipValue() throws IOException { in.skipValue(); }
    @Override public void close() throws IOException { in.close(); }
}
