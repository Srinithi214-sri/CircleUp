package com.example.circleup.dto;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

//What the client sends to edit a group. A field that is left out stays as it is.
@Data
public class GroupUpdateRequest {
    //null is allowed (= no change), but a name made only of spaces is not
    @Size(max = 100)
    @Pattern(regexp = ".*\\S.*", message = "must not be blank")
    private String groupName;

    //An empty description removes it
    @Size(max = 500)
    private String groupDescription;
}
