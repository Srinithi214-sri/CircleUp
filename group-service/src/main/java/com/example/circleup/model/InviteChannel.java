package com.example.circleup.model;

//How a personal invite reaches someone
public enum InviteChannel {
    //group-service emails the link. Only the account with that email address can use it.
    EMAIL,
    //The inviter sends the link from their own WhatsApp or Messages app. It works once, for whoever opens it
    //first, because phone numbers are not stored with accounts.
    PHONE
}
