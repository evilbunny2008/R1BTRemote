package com.odiousapps.btremote;

// Lives in the app process, where a media key can be handed straight to another app
interface IMediaKeyHandler {
    // Sends the key to the user's preferred player; false if none is set or it's gone
    boolean sendToPreferred(int keyCode);
}
