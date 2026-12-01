package org.example.meetingbe.dto;

import jakarta.persistence.*;


public class Register {
    public Register() {}
    @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Email @jakarta.validation.constraints.Size(max = 50)
    private String email;
    @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(min = 8, max = 64)
    private String password;
    @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = 50)
    private String userName;

    public Register(String email, String password, String userName) {
        this.email = email;
        this.password = password;
        this.userName = userName;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }

    public String getUserName() {
        return userName;
    }

    public void setUserName(String userName) {
        this.userName = userName;
    }
}
