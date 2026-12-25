package com.example.circleup.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Size;
import lombok.Data;

//Who to invite: an email address or a phone number, exactly one of them.
//The phone number needs its country code, e.g. "+91 98765 43210"; spaces, dashes and brackets are ignored.
@Data
public class CreateInviteRequest {
    @Email
    @Size(max = 254)
    private String email;

    @Size(max = 30)
    private String phone;

    //Spaces around a pasted address are dropped before @Email checks it, and a blank one counts as not given
    public void setEmail(String email) {
        this.email = email == null || email.isBlank() ? null : email.strip();
    }

    public void setPhone(String phone) {
        this.phone = phone == null || phone.isBlank() ? null : phone.strip();
    }
}
