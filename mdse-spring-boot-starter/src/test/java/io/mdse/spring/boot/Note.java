package io.mdse.spring.boot;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;

@Entity
class Note {
    
    @Id
    Long id;
    String title;
}
