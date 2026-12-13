package com.studentonboarding.notify;

public enum Channel {
    SMS, WHATSAPP, EMAIL;
    public boolean isMobile() { return this != EMAIL; }
}
