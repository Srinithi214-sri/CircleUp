package com.example.circleup.realtime.call;

//The steps of setting up a WebRTC call between two browsers. This service only carries them;
//what they mean is up to the browsers and the Call service.
public enum CallSignalKind {
    RING,          //"I'm calling you"
    ACCEPT,        //"I'll pick up"
    DECLINE,       //"I won't pick up"
    OFFER,         //WebRTC session description from the caller
    ANSWER,        //WebRTC session description from the callee
    ICE_CANDIDATE, //A network route one browser found
    HANG_UP        //"The call is over"
}
