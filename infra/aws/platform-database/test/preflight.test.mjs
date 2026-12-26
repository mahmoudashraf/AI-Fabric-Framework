import assert from 'node:assert/strict';
import test from 'node:test';
import {preflight} from '../preflight.mjs';

const cfg={environment:'staging',account:'000000000000',version:'18.6'};
const offer={Engine:'postgres',DBInstanceClass:'db.t4g.micro',EngineVersion:'18.6',Vpc:true,StorageType:'gp3',
  SupportsStorageEncryption:true,MinStorageSize:20,MaxStorageSize:65536,AvailabilityZones:[{},{}]};
function reader(overrides={},dbs=[]) {
  return (service,operation)=>{
    if(service==='sts' && operation==='get-caller-identity')return {Account:cfg.account};
    if(operation==='describe-orderable-db-instance-options')return {OrderableDBInstanceOptions:[{...offer,...overrides}]};
    if(operation==='describe-db-instances')return {DBInstances:dbs};
    throw new Error('Unexpected AWS operation');
  };
}
test('staging offering is checked before provisioning, never provisioned by preflight',()=>{
  assert(preflight(cfg,reader()).orderable);
  assert.throws(()=>preflight({...cfg,account:'111111111111'},reader()),/Wrong AWS/);
  assert.throws(()=>preflight({...cfg,version:'18.4'},reader()),/minor/);
  for(const patch of [{StorageType:'gp2'},{Vpc:false},{SupportsStorageEncryption:false},{MinStorageSize:50},{AvailabilityZones:[{}]}])
    assert.throws(()=>preflight(cfg,reader(patch)),/reprice/);
  assert.throws(()=>preflight(cfg,reader({},[{DBInstanceIdentifier:'loomai-staging-control'}])),/Existing/);
});
test('Stockholm staging and Frankfurt production cannot be interchanged',()=>{
  assert.equal(preflight(cfg,reader()).region,'eu-north-1');
  assert.equal(preflight({...cfg,region:'eu-north-1'},reader()).region,'eu-north-1');
  const never=()=>assert.fail('No AWS call should be made');
  assert.throws(()=>preflight({...cfg,region:'eu-central-1'},never),/Unreviewed/);
  assert.throws(()=>preflight({...cfg,environment:'production',region:'eu-north-1'},never),/Unreviewed/);
  assert.throws(()=>preflight({...cfg,region:'us-east-1'},never),/Unreviewed/);
  assert.throws(()=>preflight({...cfg,version:'18.00'},never),/minor/);
});
test('production defaults to Multi-AZ and requires the reviewed larger class',()=>{
  const prod={...cfg,environment:'production'};
  assert.throws(()=>preflight(prod,reader()),/reprice/);
  assert.throws(()=>preflight(prod,reader({DBInstanceClass:'db.t4g.small'})),/reprice/);
  assert(preflight(prod,reader({DBInstanceClass:'db.t4g.small',MultiAZCapable:true})).orderable);
});

test('the explicit single-zone pilot must stay private and cannot downgrade a standby',()=>{
  const prod={...cfg,environment:'production',availability:'single-az'};
  const option={DBInstanceClass:'db.t4g.small',MultiAZCapable:true};
  const existing={...option,DBInstanceIdentifier:'loomai-production-control',Engine:'postgres',
    EngineVersion:prod.version,MultiAZ:false,StorageEncrypted:true,DeletionProtection:true,
    PubliclyAccessible:false,BackupRetentionPeriod:35};
  assert.equal(preflight(prod,reader(option,[existing])).availability,'single-az');
  for(const change of [{MultiAZ:true},{MultiAZ:undefined},{PubliclyAccessible:true},{PubliclyAccessible:undefined},
    {BackupRetentionPeriod:1},{StorageEncrypted:false},{DeletionProtection:false}])
    assert.throws(()=>preflight(prod,reader(option,[{...existing,...change}])));
  assert.throws(()=>preflight({...prod,availability:undefined},reader(option,[existing])));
  assert.throws(()=>preflight({...prod,availability:'single'},reader(option)),/availability/);
  assert.throws(()=>preflight({...cfg,availability:'single-az'},reader()),/availability/);
  assert.throws(()=>preflight(prod,reader()),/reprice/);
});

test('gateway profile requires paid access, local-only database routes, TLS and protected backups',()=>{
  const prod={...cfg,environment:'production',availability:'single-az',access:'dedicated-gateway'};
  const name='loomai-production-control';
  const option={DBInstanceClass:'db.t4g.small'};
  const db={...option,DBInstanceIdentifier:name,DBInstanceStatus:'available',Engine:'postgres',
    EngineVersion:cfg.version,MultiAZ:false,StorageEncrypted:true,DeletionProtection:true,StorageType:'gp3',
    PubliclyAccessible:false,BackupRetentionPeriod:35,AllocatedStorage:20,
    Endpoint:{Address:name+'.sample.eu-central-1.rds.amazonaws.com',Port:5432},
    VpcSecurityGroups:[{Status:'active',VpcSecurityGroupId:'sg-control'}],
    DBParameterGroups:[{DBParameterGroupName:name,ParameterApplyStatus:'in-sync'}],
    DBSubnetGroup:{DBSubnetGroupName:name,VpcId:'vpc-control',Subnets:['a','b'].map(zone=>({
      SubnetIdentifier:'subnet-'+zone,SubnetStatus:'Active',SubnetAvailabilityZone:{Name:'eu-central-1'+zone}}))}};
  const check=({plan='PAID',dbs=[db],days=35,ip='10.219.41.10/32',tls='1',extraRoutes=[]}={})=>
    preflight(prod,(service,operation,...args)=>{
      switch(operation) {
        case 'get-account-plan-state':return {accountPlanType:plan,accountPlanStatus:'ACTIVE'};
        case 'describe-security-groups':return {SecurityGroups:[{GroupId:'sg-control',VpcId:'vpc-control',IpPermissions:[
          {IpProtocol:'tcp',FromPort:5432,ToPort:5432,IpRanges:[{CidrIp:ip}],Ipv6Ranges:[],UserIdGroupPairs:[],PrefixListIds:[]}]}]};
        case 'describe-route-tables':return {RouteTables:[{Associations:[{SubnetId:'subnet-a'},{SubnetId:'subnet-b'}],
          Routes:[{GatewayId:'local',DestinationCidrBlock:'10.219.41.0/24'},...extraRoutes]}]};
        case 'describe-db-parameters':return {Parameters:[{ParameterName:'rds.force_ssl',ParameterValue:tls}]};
        case 'get-object-lock-configuration':return {ObjectLockConfiguration:{ObjectLockEnabled:'Enabled',
          Rule:{DefaultRetention:{Days:days,Mode:'GOVERNANCE'}}}};
        case 'get-public-access-block':return {PublicAccessBlockConfiguration:{a:true,b:true,c:true,d:true}};
        case 'get-bucket-versioning':return {Status:'Enabled'};
        default:return reader(option,dbs)(service,operation,...args);
      }
    });
  assert.equal(check({dbs:[]}).privateDatabaseVerified,false);
  assert.equal(check().privateDatabaseVerified,true);
  assert.equal(check().cutoverAllowed,false);
  assert.throws(()=>check({plan:'FREE'}),/paid account/);
  assert.throws(()=>check({ip:'192.0.2.21/32'}),/exposure/);
  assert.throws(()=>check({extraRoutes:[{GatewayId:'igw-public',DestinationCidrBlock:'0.0.0.0/0'}]}),/subnet route/);
  assert.throws(()=>check({dbs:[{...db,DBSubnetGroup:{...db.DBSubnetGroup,
    Subnets:db.DBSubnetGroup.Subnets.map(s=>({...s,SubnetIdentifier:'subnet-a'}))}}]}),/private database network/);
  assert.throws(()=>check({tls:'0'}),/TLS/);
  assert.throws(()=>check({days:7}),/archive safeguards/);
  assert.throws(()=>preflight({...cfg,access:prod.access},reader()),/access profile/);
});

test('Stockholm production pilot rejects other accounts, paid drift and staging endpoints',()=>{
  const pilot={...cfg,account:'123456789012',environment:'production',availability:'single-az',region:'eu-north-1',access:'stockholm-free'};
  const check=(changes={},type='FREE',dbs=[])=>preflight({...pilot,...changes},(service,operation)=>{
    if(service==='sts') return {Account:pilot.account};
    if(service==='freetier') return {accountPlanType:type,accountPlanStatus:'ACTIVE',accountPlanRemainingCredits:{unit:'USD',amount:25}};
    return reader({},dbs)(service,operation);
  });
  assert.equal(check().instanceClass,'db.t4g.micro');
  assert.equal(check().cutoverAllowed,false);
  assert.throws(()=>check({account:'111111111111'}),/Stockholm/);
  assert.throws(()=>check({region:'eu-central-1'}),/Stockholm/);
  assert.throws(()=>check({environment:'staging'}),/availability/);
  assert.throws(()=>check({},'PAID'),/free account/);
  const db={DBInstanceIdentifier:'loomai-production-control',DBInstanceStatus:'available',DBInstanceClass:'db.t4g.micro',
    Engine:'postgres',EngineVersion:'18.6',StorageEncrypted:true,DeletionProtection:true,MultiAZ:false,PubliclyAccessible:false,
    TagList:[{Key:'Profile',Value:'stockholm-free-production'}],AllocatedStorage:20,StorageType:'gp3',BackupRetentionPeriod:1,
    Endpoint:{Address:'loomai-staging-control.example.eu-north-1.rds.amazonaws.com',Port:5432}};
  assert.throws(()=>check({},'FREE',[db]),/endpoint/);
  assert.throws(()=>check({},'FREE',[{...db,PubliclyAccessible:true}]),/protected settings/);
  assert.throws(()=>check({},'FREE',[{...db,TagList:[]}]),/Unrecognized production/);
});

test('one-day rehearsal verifies exact network and TLS; never permits cutover',()=>{
  const name='loomai-staging-control';
  const rule={IpProtocol:'tcp',FromPort:5432,ToPort:5432,IpRanges:[{CidrIp:'192.0.2.21/32'}],
    Ipv6Ranges:[],UserIdGroupPairs:[],PrefixListIds:[]};
  const db={DBInstanceIdentifier:name,DBInstanceStatus:'available',DBInstanceClass:'db.t4g.micro',
    TagList:[{Key:'DataUse',Value:'empty-pilot-only'}],Engine:'postgres',EngineVersion:'18.6',
    BackupRetentionPeriod:1,MultiAZ:false,StorageType:'gp3',AllocatedStorage:20,DeletionProtection:true,
    StorageEncrypted:true,PubliclyAccessible:true,Endpoint:{Address:name+'.sample.eu-north-1.rds.amazonaws.com',Port:5432},
    VpcSecurityGroups:[{Status:'active',VpcSecurityGroupId:'sg-test'}],
    DBParameterGroups:[{DBParameterGroupName:name,ParameterApplyStatus:'in-sync'}]};
  const check=(changes={},rules=[rule],tls='1',days=7)=>preflight(cfg,(service,operation,...args)=>{
    if(operation==='get-object-lock-configuration')return {ObjectLockConfiguration:{ObjectLockEnabled:'Enabled',
      Rule:{DefaultRetention:{Days:days,Mode:'GOVERNANCE'}}}};
    if(operation==='get-public-access-block')return {PublicAccessBlockConfiguration:{a:true,b:true,c:true,d:true}};
    if(operation==='get-bucket-versioning')return {Status:'Enabled'};
    if(operation==='describe-security-groups')return {SecurityGroups:[{GroupId:'sg-test',IpPermissions:rules}]};
    if(operation==='describe-db-parameters')return {Parameters:[{ParameterName:'rds.force_ssl',ParameterValue:tls}]};
    return reader({},[{...db,...changes}])(service,operation,...args);
  });
  assert.equal(check().cutoverAllowed,false);
  const archived={TagList:[{Key:'DataUse',Value:'staging-nightly-archive'}]};
  assert.equal(check(archived).nightlyArchiveRequired,true);
  assert.throws(()=>check(archived,[rule],'1',1),/archive safeguards/);
  assert.throws(()=>check(archived,[rule],'0'),/TLS/);
  assert.throws(()=>check({TagList:[]}),/short backup/);
  assert.throws(()=>check({DBInstanceStatus:'creating'}),/not available/);
  assert.throws(()=>check({VpcSecurityGroups:[...db.VpcSecurityGroups,...db.VpcSecurityGroups]}),/attached/);
  assert.throws(()=>check({},[rule,rule]),/exposure/);
  for(const extra of [{Ipv6Ranges:[{CidrIpv6:'::/0'}]},{UserIdGroupPairs:[{}]},
    {PrefixListIds:[{}]},{IpRanges:[{CidrIp:'0.0.0.0/0'}]},{ToPort:5433}])
    assert.throws(()=>check({},[{...rule,...extra}]),/exposure/);
  assert.throws(()=>check({},[rule],'0'),/TLS/);
});
