package com.ujsbox.feature.academic

import com.ujsbox.core.common.CampusModuleEntry
import com.ujsbox.core.common.ModuleId
import com.ujsbox.core.common.RemoteConfigStore

class AcademicModuleEntry(config: RemoteConfigStore) : CampusModuleEntry {
    override val id = ModuleId.ACADEMIC
    override val availability = config.availabilityFor(id)
}
