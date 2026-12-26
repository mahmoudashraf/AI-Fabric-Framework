#!/usr/bin/env node
// Read-only. Caller chooses an authenticated profile; never initiates login or applies a plan.
import {execFileSync} from 'node:child_process';
import {pathToFileURL} from 'node:url';
import assert from 'node:assert/strict';

function verifyRestrictedDatabase(db,request,gateway,region) {
  assert(db.DBInstanceStatus==='available','Database is not available yet');
  const address=new RegExp('^loomai-'+(gateway?'production':'staging')+'-control[.][a-z0-9]+[.]'+region+'[.]rds[.]amazonaws[.]com$');
  assert(db.PubliclyAccessible === !gateway && db.MultiAZ===false && db.BackupRetentionPeriod===(region==='eu-central-1'?35:1) &&
    db.AllocatedStorage===20 && db.StorageType==='gp3' && db.Endpoint?.Port===5432 &&
    address.test(db.Endpoint.Address),'Review endpoint, storage and backup window');
  const groups=db.VpcSecurityGroups;
  assert(groups?.length===1 && groups[0].Status==='active','Review attached database security groups');
  const {SecurityGroups}=request('ec2','describe-security-groups','--group-ids',groups[0].VpcSecurityGroupId);
  const rules=SecurityGroups[0]?.IpPermissions;
  assert(SecurityGroups.length===1 && SecurityGroups[0].GroupId===groups[0].VpcSecurityGroupId &&
    rules?.length===1 && rules[0].IpProtocol==='tcp' && rules[0].FromPort===5432 &&
    rules[0].ToPort===5432 && rules[0].IpRanges?.length===1 &&
    rules[0].IpRanges[0].CidrIp===(gateway?'10.219.41.10/32':'192.0.2.21/32') &&
    ['Ipv6Ranges','UserIdGroupPairs','PrefixListIds'].every(k=>rules[0][k]?.length===0),
    'Unexpected database network exposure');
  if(gateway) {
    const group=db.DBSubnetGroup;
    assert(group?.DBSubnetGroupName===db.DBInstanceIdentifier && group.VpcId &&
      group.VpcId===SecurityGroups[0].VpcId && group.Subnets?.length===2 &&
      group.Subnets.every(s=>new RegExp('^'+region+'[a-z]$').test(s.SubnetAvailabilityZone?.Name)) &&
      new Set(group.Subnets.map(s=>s.SubnetAvailabilityZone.Name)).size===2 &&
      new Set(group.Subnets.map(s=>s.SubnetIdentifier)).size===2,
      'Unexpected private database network');
    const {RouteTables}=request('ec2','describe-route-tables','--filters','Name=vpc-id,Values='+group.VpcId);
    for(const subnet of group.Subnets) {
      const routes=RouteTables.filter(t=>t.Associations.some(a=>a.SubnetId===subnet.SubnetIdentifier));
      assert(subnet.SubnetIdentifier && subnet.SubnetStatus==='Active' && routes.length===1 &&
        routes[0].Routes.length===1 && routes[0].Routes[0].GatewayId==='local' &&
        routes[0].Routes[0].DestinationCidrBlock==='10.219.41.0/24','Unexpected database subnet route');
    }
  }
  assert(db.DBParameterGroups?.length===1 && db.DBParameterGroups[0].ParameterApplyStatus==='in-sync' &&
    db.DBParameterGroups[0].DBParameterGroupName===db.DBInstanceIdentifier,'Database parameters not in sync');
  const {Parameters}=request('rds','describe-db-parameters','--db-parameter-group-name',db.DBInstanceIdentifier,
    '--filters','Name=parameter-name,Values=rds.force_ssl');
  assert(Parameters.some(p=>p.ParameterName==='rds.force_ssl' && p.ParameterValue==='1'),'TLS is not enforced');
}

export function preflight(config,request) {
  assert(/^\d{12}$/.test(config.account),'Pin an AWS account ID');
  assert(['production','staging'].includes(config.environment),'Invalid environment');
  assert(/^18\.(?:[6-9]|[1-9]\d+)(?:-R\d+)?$/.test(config.version),'Require a reviewed PostgreSQL 18 minor');
  const pilot=config.access==='stockholm-free';
  if(pilot)assert(config.account==='123456789012' && config.region==='eu-north-1' && config.version==='18.6',
    'Unreviewed Stockholm pilot');
  const region=config.environment==='staging'||pilot?'eu-north-1':'eu-central-1';
  assert(config.region===undefined || config.region===region,'Unreviewed database region');
  const prod=config.environment==='production';
  const availability=config.availability??(prod?'multi-az':'single-az');
  assert(config.availability===undefined || (prod && ['multi-az','single-az'].includes(availability)),
    'Only production has a selectable availability profile');
  const standby=availability==='multi-az';
  const gateway=config.access==='dedicated-gateway'||pilot;
  assert(config.access===undefined || (prod && !standby && gateway),'Unexpected access profile');
  const id=request('sts','get-caller-identity');
  assert(id.Account===config.account,'Wrong AWS account');
  if(gateway) {
    const plan=request('freetier','get-account-plan-state');
    if(pilot)assert(plan.accountPlanType==='FREE' && plan.accountPlanStatus==='ACTIVE' &&
      plan.accountPlanRemainingCredits?.unit==='USD' && plan.accountPlanRemainingCredits.amount>0,
      'Check free account and remaining credit before proceeding');
    else assert(plan.accountPlanType==='PAID' && plan.accountPlanStatus==='ACTIVE','AWS paid account not confirmed');
  }
  const size=prod&&!pilot?'db.t4g.small':'db.t4g.micro';
  const {OrderableDBInstanceOptions:options}=request('rds','describe-orderable-db-instance-options',
    '--engine','postgres','--engine-version',config.version,'--db-instance-class',size,'--vpc');
  const eligible=options.some(o=>o.DBInstanceClass===size && o.EngineVersion===config.version &&
    o.Engine==='postgres' && o.Vpc && o.StorageType==='gp3' && o.SupportsStorageEncryption &&
    o.MinStorageSize<=20 && o.MaxStorageSize>=20 && (!standby||o.MultiAZCapable) && o.AvailabilityZones.length>=2);
  assert(eligible,'Stop and reprice: no matching encrypted 20 GiB gp3 offering');
  const name='loomai-'+config.environment+'-control';
  const {DBInstances:dbs}=request('rds','describe-db-instances');
  const current=dbs.find(db=>db.DBInstanceIdentifier===name);
  const emptyPilot=current?.TagList?.some(tag=>tag.Key==='DataUse' && tag.Value==='empty-pilot-only') ?? false;
  const archived=current?.TagList?.some(tag=>tag.Key==='DataUse' && tag.Value==='staging-nightly-archive') ?? false;
  if(current) {
    assert(current.Engine==='postgres' && current.StorageEncrypted && current.DeletionProtection &&
      current.EngineVersion===config.version && current.DBInstanceClass===size &&
      (!prod||(!emptyPilot && !archived && current.PubliclyAccessible===false && current.MultiAZ===standby)),
      'Existing database differs from expected protected settings');
    if(pilot)assert(current.TagList?.some(t=>t.Key==='Profile' && t.Value==='stockholm-free-production'),
      'Unrecognized production database');
    if(emptyPilot || archived || gateway)verifyRestrictedDatabase(current,request,gateway,region);
    else assert(current.BackupRetentionPeriod>=(prod?35:7),'Unexpected short backup window');
    if(archived || (gateway && !pilot)) {
      const scope=['--bucket',name+'-'+config.account+'-'+region,'--expected-bucket-owner',config.account];
      const lock=request('s3api','get-object-lock-configuration',...scope).ObjectLockConfiguration;
      const block=request('s3api','get-public-access-block',...scope).PublicAccessBlockConfiguration;
      assert(!emptyPilot && lock?.ObjectLockEnabled==='Enabled' && lock.Rule?.DefaultRetention?.Days===(gateway?35:7) &&
        lock.Rule.DefaultRetention.Mode==='GOVERNANCE' && Object.keys(block).length===4 &&
        Object.values(block).every(Boolean) && request('s3api','get-bucket-versioning',...scope).Status==='Enabled',
        'Missing archive safeguards');
    }
  }
  return {account:id.Account,environment:config.environment,region,
    instanceClass:size,version:config.version,availability,orderable:true,existing:!!current,emptyPilot,
    ...(emptyPilot && {backupDays:1,cutoverAllowed:false,access:'one.com staging only; TLS required'}),
    ...(archived && {backupDays:1,archiveDays:7,nightlyArchiveRequired:true}),
    ...(gateway && {access:config.access,cutoverAllowed:false,privateDatabaseVerified:!!current}),
    ...(pilot && {backupDays:1,independentArchive:false}),
    next:archived?'Verify current restore receipts, upload-only timer, roles and writer fencing':
      emptyPilot?'Keep empty. Verify independent recovery and obtain data move approval':
      current?'Check ownership and Terraform state before any action':'Review network, price, IAM, quotas and Terraform plan'};
}

if(process.argv[1] && import.meta.url===pathToFileURL(process.argv[1]).href) {
  const [environment,account,version,region=environment==='staging'?'eu-north-1':'eu-central-1',availability,access]=process.argv.slice(2);
  try {
    assert(process.argv.length<=8,'Unexpected preflight arguments');
    console.log(preflight({environment,account,version,region,availability,access},(...args)=>JSON.parse(execFileSync('aws',
      [...args,'--region',region,'--output','json','--no-cli-pager'],
      {timeout:60000,maxBuffer:8*1024*1024,encoding:'utf8',stdio:['ignore','pipe','pipe']}))));
  } catch(e) {
    console.error(e instanceof assert.AssertionError ? e.message : 'AWS preflight failed. Check the short-lived session and read permissions.');
    process.exitCode=1;
  }
}
