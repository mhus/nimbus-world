package de.mhus.nimbus.world.generator.genesis;

import de.mhus.nimbus.world.shared.workflow.JournalRecord;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Epoch of the main world a new zone is there in already. */
@Data
@AllArgsConstructor
@NoArgsConstructor
public class CopiedEpochRecord implements JournalRecord {
    private int epoch;
}
