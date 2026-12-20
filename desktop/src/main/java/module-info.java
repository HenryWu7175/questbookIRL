/** JavaFX desktop application. Gson needs reflection only on persistence records. */
module irlquestbook {
    requires java.net.http;
    requires jdk.httpserver;
    requires jdk.crypto.ec;
    requires irlquestbook.shared;
    requires javafx.controls;
    requires com.google.gson;
    requires org.kordamp.ikonli.core;
    requires org.kordamp.ikonli.javafx;
    requires org.kordamp.ikonli.feather;

    exports irlquestbook to
            javafx.graphics;

    opens irlquestbook.service to
            com.google.gson;
}
