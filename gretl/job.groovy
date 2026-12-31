import java.nio.file.Files

// Schema setup supplies the empty links basket. Run one writer at a time.
parameter('dbSchema', description: 'SO-LEX schema')
parameter('indexDir', type: 'path', description: 'Persistent Lucene directory')
parameter('runDir', type: 'path', description: 'New run directory or prepared inputs for document jobs')
parameter('archive', type: 'path', description: 'Shared originals archive for document jobs')
parameter('dryRun', type: 'boolean', defaultValue: true, description: 'Preview archive or index cleanup')
parameter('cleanupReport', type: 'path', description: 'Archive cleanup preview CSV')
parameter('source', defaultValue: 'both', description: 'rrb, bgs, ger or both')
parameter('prepared', type: 'boolean', defaultValue: false, description: 'Use existing JSON inputs')
parameter('rrbNumber', description: 'Single confirmed RRB withdrawal (YYYY/N)')
parameter('rrbNumbers', description: 'Comma-separated decision numbers')
parameter('fromDate', description: 'First session date (YYYY-MM-DD)')
parameter('toDate', description: 'Last session date (YYYY-MM-DD)')
parameter('bgsNumbers', description: 'Comma-separated BGS numbers')
parameter('force', type: 'boolean', defaultValue: false, description: 'Reprocess all selected documents')
parameter('offline', type: 'boolean', defaultValue: false, description: 'Only use local originals')

action('checkSchema') {
    if (parameter('dbSchema') == null || !(parameter('dbSchema') ==~ /[a-z_][a-z0-9_]{0,62}/))
        throw new IllegalArgumentException('Invalid schema')
}

task('validateRegister', IliValidator, dependsOn: 'checkSchema') {
    dataFiles = [file('kuerzelregister.xtf')]
    modelDirectory = file('../model')
}

task('clearRegisterLinks', SqlExecutor, dependsOn: 'validateRegister') {
    database = 'solex'
    scripts = [file('sql/link/clear.sql')]
    sqlParameters = [dbSchema: parameter('dbSchema')]
}

task('replaceRegister', Ili2pgReplace, dependsOn: 'clearRegisterLinks') {
    database = 'solex'
    schema = parameter('dbSchema')
    modelNames = ['SO_AGI_Legal_20261222']
    modelDirectories = [file('../model')]
    dataFiles = result('validateRegister').files
    datasetNames = ['kuerzelregister']
    disableValidation = true
    importTid = true
    importBid = true
}

action('prepare', dependsOn: 'checkSchema') {
    if (parameter('runDir') == null || parameter('archive') == null)
        throw new IllegalArgumentException('Document jobs require runDir and archive')
    def source = parameter('source')
    if (!(source in ['rrb', 'bgs', 'both', 'ger']))
        throw new IllegalArgumentException('Expected source=rrb, bgs, ger or both')
    def rrbFilter = parameter('rrbNumbers') != null || parameter('fromDate') != null || parameter('toDate') != null
    def bgsFilter = parameter('bgsNumbers') != null
    if ((source == 'ger' && (rrbFilter || bgsFilter)) || (source == 'rrb' && bgsFilter) || (source == 'bgs' && rrbFilter))
        throw new IllegalArgumentException('Filter does not match selected source')
    def dir = parameter('runDir')
    if (parameter('prepared')) {
        if (rrbFilter || bgsFilter || parameter('offline') || parameter('force'))
            throw new IllegalArgumentException('Prepared inputs do not accept fetch parameters')
    } else {
        Files.createDirectory(dir)
    }
}

def query = { template, target, schema ->
    Files.writeString(target, Files.readString(template).replace('${dbSchema}', schema))
}

task('rrbInventory', CsvExport, dependsOn: 'prepare',
        when: { !parameter('prepared') && parameter('source') in ['rrb', 'both'] }) {
    database = 'solex'
    sqlFile = query(file('sql/rrb_inventory.sql'), workPath('rrb.sql'), parameter('dbSchema'))
    dataFile = parameter('runDir').resolve('rrb-inventory.csv')
    valueSeparator = ','
    firstLineIsHeader = true
    encoding = 'UTF-8'
}

task('bgsInventory', CsvExport, dependsOn: 'prepare',
        when: { !parameter('prepared') && parameter('source') in ['bgs', 'both'] }) {
    database = 'solex'
    sqlFile = query(file('sql/bgs_inventory.sql'), workPath('bgs.sql'), parameter('dbSchema'))
    dataFile = parameter('runDir').resolve('bgs-inventory.csv')
    valueSeparator = ','
    firstLineIsHeader = true
    encoding = 'UTF-8'
}

task('cleanupArchive', SoLexArchiveCleanup, dependsOn: ['rrbInventory', 'bgsInventory']) {
    if (parameter('source') != 'both' || parameter('prepared') || parameter('force') || parameter('offline') ||
            ['rrbNumbers', 'bgsNumbers', 'fromDate', 'toDate'].any { parameter(it) != null })
        throw new IllegalArgumentException('Cleanup requires both complete inventories without fetch options')
    archive = parameter('archive')
    schema = parameter('dbSchema')
    rrbInventory = result('rrbInventory').file
    bgsInventory = result('bgsInventory').file
    report = parameter('cleanupReport')
    dryRun = parameter('dryRun')
}

task('fetchRrb', SoLexRrbFetch, dependsOn: 'rrbInventory',
        when: { !parameter('prepared') && parameter('source') in ['rrb', 'both'] }) {
    inventory = result('rrbInventory').file
    archive = parameter('archive')
    output = parameter('runDir').resolve('rrb')
    if (parameter('rrbNumbers') != null) {
        rrbNumbers = parameter('rrbNumbers').split(',', -1).collect { it.trim() }
    }
    if (parameter('fromDate') != null) fromDate = parameter('fromDate')
    if (parameter('toDate') != null) toDate = parameter('toDate')
    force = parameter('force')
    offline = parameter('offline')
}

task('fetchBgs', SoLexBgsFetch, dependsOn: 'bgsInventory',
        when: { !parameter('prepared') && parameter('source') in ['bgs', 'both'] }) {
    inventory = result('bgsInventory').file
    archive = parameter('archive')
    output = parameter('runDir').resolve('bgs')
    if (parameter('bgsNumbers') != null) {
        bgsNumbers = parameter('bgsNumbers').split(',', -1).collect { it.trim() }
    }
    force = parameter('force')
    offline = parameter('offline')
}

task('gerInventory', CsvExport, dependsOn: 'prepare',
        when: { !parameter('prepared') && parameter('source') == 'ger' }) {
    database = 'solex'
    sqlFile = query(file('sql/ger_inventory.sql'), workPath('ger.sql'), parameter('dbSchema'))
    dataFile = parameter('runDir').resolve('ger-inventory.csv')
    valueSeparator = ','
    firstLineIsHeader = true
    encoding = 'UTF-8'
}

task('fetchGer', SoLexGerFetch, dependsOn: 'gerInventory',
        when: { !parameter('prepared') && parameter('source') == 'ger' }) {
    inventory = result('gerInventory').file
    catalogue = file('ger.tsv')
    archive = parameter('archive').resolve('ger')
    output = parameter('runDir').resolve('ger')
    force = parameter('force')
    offline = parameter('offline')
}

task('checkInputs', SoLexCheckInputs, dependsOn: ['fetchRrb', 'fetchBgs', 'fetchGer']) {
    archive = parameter('archive')
    def dir = parameter('runDir')
    def source = parameter('source')
    gerInput = source == 'ger' ? dir.resolve('ger') : Files.createDirectory(workPath('empty-ger'))
    rrbInput = source in ['bgs', 'ger'] ? Files.createDirectory(workPath('empty-rrb')) : dir.resolve('rrb')
    bgsInput = source in ['rrb', 'ger'] ? Files.createDirectory(workPath('empty-bgs')) : dir.resolve('bgs')
}

task('rrb', SoLexRrbImport, dependsOn: 'checkInputs', when: { parameter('source') in ['rrb', 'both'] }) {
    archive = parameter('archive')
    input = parameter('runDir').resolve('rrb')
    modelDirectory = file('../model')
}

task('bgs', SoLexBgsImport, dependsOn: 'checkInputs', when: { parameter('source') in ['bgs', 'both'] }) {
    archive = parameter('archive')
    input = parameter('runDir').resolve('bgs')
    modelDirectory = file('../model')
}

task('ger', SoLexGerImport, dependsOn: 'checkInputs', when: { parameter('source') == 'ger' }) {
    archive = parameter('archive').resolve('ger')
    input = parameter('runDir').resolve('ger')
    modelDirectory = file('../model')
}

action('transfers', dependsOn: ['rrb', 'bgs', 'ger']) {
    def files = []
    if (parameter('source') == 'ger') files.addAll(result('ger').files)
    if (parameter('source') in ['rrb', 'both']) files.addAll(result('rrb').files)
    if (parameter('source') in ['bgs', 'both']) files.addAll(result('bgs').files)
    if (files.isEmpty()) finishJob('No changes')
    // Keep the transfer order aligned with the dataset names derived by GRETL.
    return files.sort()
}

task('validate', IliValidator, dependsOn: 'transfers') {
    dataFiles = result('transfers')
    modelDirectory = file('../model')
}

task('clearLinks', SqlExecutor, dependsOn: 'validate') {
    database = 'solex'
    scripts = [file('sql/link/clear.sql')]
    sqlParameters = [dbSchema: parameter('dbSchema')]
}

task('replaceDocuments', Ili2pgReplace, dependsOn: 'clearLinks') {
    database = 'solex'
    schema = parameter('dbSchema')
    modelNames = ['SO_AGI_Legal_20261222']
    modelDirectories = [file('../model')]
    dataFiles = result('validate').files
    datasetNamesFromTransferFiles = true
    disableValidation = true
    importTid = true
    importBid = true
}

// Each SqlExecutor runs all scripts in one transaction. The stand-alone
// rebuild includes the deletion, so a failed relink preserves the old graph.
def linkScripts = ['sources', 'laws', 'decisions', 'elements', 'subdivisions', 'store', 'publications']

task('load', SqlExecutor, dependsOn: 'replaceDocuments') {
    database = 'solex'
    scripts = linkScripts.collect { file("sql/link/${it}.sql") }
    sqlParameters = [dbSchema: parameter('dbSchema')]
}

task('updateRegister', SqlExecutor, dependsOn: 'replaceRegister') {
    database = 'solex'
    scripts = linkScripts.collect { file("sql/link/${it}.sql") }
    sqlParameters = [dbSchema: parameter('dbSchema')]
}

task('relink', SqlExecutor, dependsOn: 'checkSchema') {
    database = 'solex'
    scripts = (['clear'] + linkScripts).collect { file("sql/link/${it}.sql") }
    sqlParameters = [dbSchema: parameter('dbSchema')]
}

// Stop all readers before deleting old generations. No database access.
task('cleanupIndexes', SoLexIndexCleanup) {
    directory = parameter('indexDir')
    dryRun = parameter('dryRun')
}

task('reindex', SoLexReindex, dependsOn: 'checkSchema') {
    database = 'solex'
    schema = parameter('dbSchema')
    directory = parameter('indexDir')
}

// Manual withdrawal only. Check the selection before touching any links.
task('checkWithdrawal', SqlExecutor, dependsOn: 'checkSchema') {
    def number = parameter('rrbNumber')
    if (number == null || !(number ==~ /[0-9]{4}\/[0-9]+/))
        throw new IllegalArgumentException('Withdrawal requires one rrbNumber=YYYY/N')
    if (parameter('rrbNumbers') != null || parameter('fromDate') != null || parameter('toDate') != null ||
            parameter('bgsNumbers') != null || parameter('source') in ['bgs', 'ger'])
        throw new IllegalArgumentException('Withdrawal does not accept import filters')
    def dir = parameter('indexDir')
    if (dir == null || (Files.exists(dir) && (!Files.isDirectory(dir) || !Files.isWritable(dir))))
        throw new IllegalArgumentException('Withdrawal requires a writable indexDir')
    database = 'solex'
    scripts = [file('sql/check_withdrawal.sql')]
    sqlParameters = [dbSchema: parameter('dbSchema'), rrbNumber: number]
}

task('clearWithdrawalLinks', SqlExecutor, dependsOn: 'checkWithdrawal') {
    database = 'solex'
    scripts = [file('sql/link/clear.sql')]
    sqlParameters = [dbSchema: parameter('dbSchema')]
}

task('deleteRrb', Ili2pgDelete, dependsOn: 'clearWithdrawalLinks') {
    database = 'solex'
    schema = parameter('dbSchema')
    datasetNames = ['rrb-' + parameter('rrbNumber').replace('/', '-')]
}

task('relinkAfterWithdrawal', SqlExecutor, dependsOn: 'deleteRrb') {
    database = 'solex'
    scripts = linkScripts.collect { file("sql/link/${it}.sql") }
    sqlParameters = [dbSchema: parameter('dbSchema')]
}

task('withdrawRrb', SoLexReindex, dependsOn: 'relinkAfterWithdrawal') {
    database = 'solex'
    schema = parameter('dbSchema')
    directory = parameter('indexDir')
}

defaults 'load'
