package io.mdse.ui;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface TableDesignRepository extends JpaRepository<TableDesign, String> {
    
    List<TableDesign> findByWorkspaceIdOrderByTableName(String workspaceId);
}
