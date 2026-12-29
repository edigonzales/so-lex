// M1 only. Run against an empty pair of schemas in a disposable database.
parameter('dbSchema', required: true, description: 'Fresh schema name starting with m1_')
parameter('transfer', type: 'path', required: true, description: 'Destination for the complete XTF')

def checked = { name ->
    if (!(name ==~ /m1_[a-z0-9_]{1,40}/)) throw new IllegalArgumentException('Invalid M1 schema')
    name
}
def model = 'SO_AGI_Legal_20261222'

// Validate inputs once here. Imports reuse these checked files without revalidating.

task('check-kuerzelregister', IliValidator) {
    dataFile = file('testdata/kuerzelregister.xtf')
    modelDirectory = file('../../model')
}

task('check-bgs', IliValidator) {
    dataFile = file('testdata/bgs.xtf')
    modelDirectory = file('../../model')
}

task('check-rrb-1', IliValidator) {
    dataFile = file('testdata/rrb-1.xtf')
    modelDirectory = file('../../model')
}

task('check-rrb-2', IliValidator) {
    dataFile = file('testdata/rrb-2.xtf')
    modelDirectory = file('../../model')
}

task('check-links', IliValidator) {
    dataFile = file('../../gretl/links.xtf')
    modelDirectory = file('../../model')
}

task('check-bgs-corrected', IliValidator) {
    dataFile = file('testdata/bgs-corrected.xtf')
    modelDirectory = file('../../model')
}

task('preflight', SqlExecutor, dependsOn: ['check-kuerzelregister', 'check-bgs', 'check-rrb-1', 'check-rrb-2', 'check-links', 'check-bgs-corrected']) {
    database = 'm1'
    scripts = [file('sql/checks/fresh.sql')]
    sqlParameters = [dbSchema: checked(parameter('dbSchema'))]
}

// Load the initial datasets and verify the original wording.

task('setup', Ili2pgImportSchema, dependsOn: 'preflight') {
    database = 'm1'
    schema = checked(parameter('dbSchema'))
    modelNames = [model]
    modelDirectories = [file('../../model')]
    createBasketCol = true
    createTidCol = true
    createFk = true
    createFkIdx = true
    createEnumTabs = true
    createDatasetCol = true
    createUnique = true
    createImportTabs = true
}

task('initLinks', Ili2pgImport, dependsOn: 'setup') {
    database = 'm1'
    schema = checked(parameter('dbSchema'))
    modelNames = [model]
    modelDirectories = [file('../../model')]
    dataFiles = [file('../../gretl/links.xtf')]
    datasetNames = ['links']
    disableValidation = true
    importTid = true
    importBid = true
}

task('load', Ili2pgReplace, dependsOn: 'initLinks') {
    database = 'm1'
    schema = checked(parameter('dbSchema'))
    modelNames = [model]
    modelDirectories = [file('../../model')]
    dataFiles = [file('testdata/kuerzelregister.xtf'),
                 file('testdata/bgs.xtf'),
                 file('testdata/rrb-1.xtf'),
                 file('testdata/rrb-2.xtf')]
    datasetNames = ['kuerzelregister', 'bgs-999-99', 'rrb-2024-9001', 'rrb-2024-9002']
    disableValidation = true
    importTid = true
    importBid = true
}

task('baseline', SqlExecutor, dependsOn: 'load') {
    database = 'm1'
    scripts = [file('sql/checks/baseline.sql'),
               file('sql/link/resolve.sql'),
               file('sql/checks/evidence.sql'),
               file('sql/checks/targets.sql')]
    sqlParameters = [dbSchema: checked(parameter('dbSchema')), days: 'drei']
}

// Replace the whole law and record the corrected result.

task('clear', SqlExecutor, dependsOn: 'baseline') {
    database = 'm1'
    scripts = [file('sql/link/clear.sql')]
    sqlParameters = [dbSchema: checked(parameter('dbSchema'))]
}

task('correct', Ili2pgReplace, dependsOn: 'clear') {
    database = 'm1'
    schema = checked(parameter('dbSchema'))
    modelNames = [model]
    modelDirectories = [file('../../model')]
    dataFiles = [file('testdata/bgs-corrected.xtf')]
    datasetNames = ['bgs-999-99']
    disableValidation = true
    importTid = true
    importBid = true
}

task('relink', SqlExecutor, dependsOn: 'correct') {
    database = 'm1'
    scripts = [file('sql/link/resolve.sql'),
               file('sql/checks/evidence.sql'),
               file('sql/checks/targets.sql'),
               file('sql/checks/save.sql')]
    sqlParameters = [dbSchema: checked(parameter('dbSchema')), days: 'zehn']
}

// Repeat the same correction to check idempotence.

task('clearAgain', SqlExecutor, dependsOn: 'relink') {
    database = 'm1'
    scripts = [file('sql/link/clear.sql')]
    sqlParameters = [dbSchema: checked(parameter('dbSchema'))]
}

task('repeatReplace', Ili2pgReplace, dependsOn: 'clearAgain') {
    database = 'm1'
    schema = checked(parameter('dbSchema'))
    modelNames = [model]
    modelDirectories = [file('../../model')]
    dataFiles = [file('testdata/bgs-corrected.xtf')]
    datasetNames = ['bgs-999-99']
    disableValidation = true
    importTid = true
    importBid = true
}

task('repeatLink', SqlExecutor, dependsOn: 'repeatReplace') {
    database = 'm1'
    scripts = [file('sql/link/resolve.sql'),
               file('sql/checks/evidence.sql'),
               file('sql/checks/targets.sql')]
    sqlParameters = [dbSchema: checked(parameter('dbSchema')), days: 'zehn']
}

// Validate, export and read back into a second schema.

task('validate', Ili2pgValidate, dependsOn: 'repeatLink') {
    database = 'm1'
    schema = checked(parameter('dbSchema'))
    modelNames = [model]
    modelDirectories = [file('../../model')]
    exportTid = true
}

task('exportAll', Ili2pgExport, dependsOn: 'validate') {
    database = 'm1'
    schema = checked(parameter('dbSchema'))
    modelNames = [model]
    modelDirectories = [file('../../model')]
    dataFiles = [parameter('transfer')]
    exportTid = true
}

task('validateTransfer', IliValidator, dependsOn: 'exportAll') {
    dataFile = parameter('transfer')
    modelDirectory = file('../../model')
}

task('setupCopy', Ili2pgImportSchema, dependsOn: 'validateTransfer') {
    database = 'm1'
    schema = checked(parameter('dbSchema')) + '_copy'
    modelNames = [model]
    modelDirectories = [file('../../model')]
    createBasketCol = true
    createTidCol = true
    createFk = true
    createFkIdx = true
    createEnumTabs = true
    createDatasetCol = true
    createUnique = true
    createImportTabs = true
}

task('readBack', Ili2pgImport, dependsOn: 'setupCopy') {
    database = 'm1'
    schema = checked(parameter('dbSchema')) + '_copy'
    modelNames = [model]
    modelDirectories = [file('../../model')]
    dataFiles = [parameter('transfer')]
    datasetNames = ['m1-transfer']
    disableValidation = true
    importTid = true
    importBid = true
}

task('compare', SqlExecutor, dependsOn: 'readBack') {
    database = 'm1'
    scripts = [file('sql/checks/compare.sql')]
    sqlParameters = [dbSchema: checked(parameter('dbSchema'))]
}

defaults 'compare'
